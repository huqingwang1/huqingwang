package com.logistics.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 全局鉴权过滤器：
 * 1. 白名单（登录/注册/健康/OPTIONS）直接放行；
 * 2. 其余请求必须带 Bearer Token，解析后把 userId / roles 注入下游请求头；
 * 3. 解析失败或令牌已被吊销（#134 黑名单）一律拒绝；
 * 4. /auth/logout、/admin/auth/logout 走「登出吊销」逻辑：校验令牌有效后将其 jti 加入黑名单；
 * 5. 命中灰度比例的用户，在请求头打 x-canary=true，配合金丝雀实例。
 */
@Configuration
@RefreshScope
@EnableScheduling
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    /** 网关统一前缀，路由里通过 StripPrefix=1 剥离 */
    private static final String GATEWAY_PREFIX = "/api/";

    private static final List<String> WHITE_LIST = List.of(
            "/auth/login", "/auth/register",
            // 图形验证码：登录前就要能取图，必须匿名放行
            "/auth/captcha",
            "/admin/auth/login",
            "/actuator", "/actuator/",
            "/favicon.ico"
    );

    /**
     * 内部接口黑名单：路径以 {@code /_} 开头的一律【禁止经网关】访问。
     *
     * <p>各微服务（order/payment/notification）都提供了 {@code /_status}、{@code /_owner}、
     * {@code /_push} 这类内网聚合接口，供服务间直连调用（不经过网关）。
     * 它们刻意不带 {@code @AdminOnly}，因为内部服务伪造不了网关注入的角色头。
     * 正因如此，一旦被网关路由转发，任何登录用户都能打这些接口 ——
     * 尤其 {@code POST /api/notifications/_push} 可以伪造「退款成功」通知。
     * 所以这里在网关层直接拦掉（按路径分段匹配 {@code _} 开头的段），比在下游判令牌更可靠
     * —— 不依赖调用方自觉，也不怕有人改下游配置。</p>
     */

    /** 命中内网接口黑名单 → 403（比 401 更准确：身份有效，但无权访问该路径） */
    private Mono<Void> forbidden(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().add(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        byte[] body = "{\"code\":403,\"message\":\"内网接口不允许经网关访问\"}"
                .getBytes(StandardCharsets.UTF_8);
        return exchange.getResponse().writeWith(
                Mono.just(exchange.getResponse().bufferFactory().wrap(body)));
    }

    @Value("${jwt.secret:CHANGE_ME_JWT_SECRET_32BYTES_MINIMUM}")
    private String secret;

    @Value("${gray.release-ratio:0}")
    private int releaseRatio;

    /** 令牌吊销黑名单（#134）：未启用 jwt.blacklist-enabled 时为 null，跳过吊销校验。 */
    @Autowired(required = false)
    private TokenBlacklistService blacklist;

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    private Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        String method = exchange.getRequest().getMethod().name();

        if ("OPTIONS".equals(method)) {
            return chain.filter(exchange);
        }

        // 内网接口（/_xxx）禁止经网关访问：服务间走直连，网关只放行对外 API。
        // 注意要按【路径分段】判断，不能只看开头 —— /api/orders/_status 里的
        // 内网接口在中间段（StripPrefix=1 之后才是 /orders/_status）。
        String normalized = path.startsWith(GATEWAY_PREFIX)
                ? path.substring(GATEWAY_PREFIX.length() - 1) : path;
        for (String seg : normalized.split("/")) {
            if (seg.startsWith("_") && seg.length() > 1) {
                return forbidden(exchange);
            }
        }

        // 登出吊销：需携带有效令牌，校验通过后将其 jti 拉黑
        if (isLogoutPath(path)) {
            return handleLogout(exchange);
        }

        if (isWhiteList(path)) {
            return chain.filter(exchange);
        }

        String auth = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (auth == null || !auth.startsWith("Bearer ")) {
            return unauthorized(exchange);
        }
        try {
            Claims claims = parse(auth.substring(7));

            // #134 吊销校验
            String jti = claims.get("jti", String.class);
            if (blacklist != null && blacklist.isRevoked(jti)) {
                return unauthorized(exchange);
            }

            Long userId = Long.valueOf(claims.getSubject());
            String roles = (String) claims.get("roles");
            String username = (String) claims.get("username");

            ServerHttpRequest mutated = exchange.getRequest().mutate()
                    .header("X-User-Id", String.valueOf(userId))
                    .header("X-User-Roles", roles == null ? "" : roles)
                    .header("X-User-Name", username == null ? "" : username)
                    .build();

            // 灰度：按 userId 取模命中比例
            if (releaseRatio > 0 && (userId % 100) < releaseRatio) {
                mutated = mutated.mutate().header("x-canary", "true").build();
            }

            return chain.filter(exchange.mutate().request(mutated).build());
        } catch (Exception e) {
            return unauthorized(exchange);
        }
    }

    private boolean isLogoutPath(String path) {
        return path.endsWith("/auth/logout");
    }

    private Mono<Void> handleLogout(ServerWebExchange exchange) {
        String auth = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (auth == null || !auth.startsWith("Bearer ")) {
            return unauthorized(exchange);
        }
        try {
            Claims claims = parse(auth.substring(7));
            String jti = claims.get("jti", String.class);
            if (jti != null && blacklist != null) {
                blacklist.revoke(jti, claims.getExpiration().getTime());
            }
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            exchange.getResponse().getHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
            byte[] body = "{\"code\":200,\"message\":\"已退出登录\"}".getBytes(StandardCharsets.UTF_8);
            return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(body)));
        } catch (Exception e) {
            return unauthorized(exchange);
        }
    }

    /**
     * 白名单匹配。
     * 注意：本过滤器 order=-100，早于路由的 StripPrefix=1 执行，
     * 此时拿到的仍是带网关前缀的原始路径（如 /api/auth/login），
     * 因此需要先剥离 /api 前缀再比对，否则登录/注册会被误拦截。
     */
    private boolean isWhiteList(String path) {
        String stripped = path.startsWith(GATEWAY_PREFIX) ? path.substring(GATEWAY_PREFIX.length() - 1) : path;
        return WHITE_LIST.stream().anyMatch(w -> path.startsWith(w) || stripped.startsWith(w));
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
        byte[] body = "{\"code\":401,\"message\":\"未登录或 token 无效\"}".getBytes(StandardCharsets.UTF_8);
        return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(body)));
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
