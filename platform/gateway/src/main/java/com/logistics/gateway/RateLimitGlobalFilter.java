package com.logistics.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 网关限流过滤器（三层配额，按身份分级）。
 *
 * <p><b>为什么不用官方 RequestRateLimiter</b>：它依赖
 * {@code spring-boot-starter-data-redis-reactive}，而本项目构建环境离线、
 * 该依赖不在本地仓库中，无法引入。且当前是「单机 + Redis 仅本机」的部署形态，
 * 网关本地内存计数与 Redis 计数效果等价，因此改为自实现，不引入新依赖。
 * 若将来做多实例网关，把 {@code tryAcquire} 换成 Redis + Lua 原子脚本即可，
 * 本类的配额策略（key 规则、分级阈值、响应体）可原样复用。
 *
 * <p><b>三层配额</b>（滑动窗口，60 秒）：
 * <ul>
 *   <li>登录类接口：按来源 IP，默认 10 次/分钟 —— 压制撞库与暴力破解；</li>
 *   <li>已登录用户：按 userId（由 AuthGlobalFilter 注入的 X-User-Id），默认 300 次/分钟；</li>
 *   <li>匿名访问：按来源 IP，默认 60 次/分钟。</li>
 * </ul>
 *
 * <p><b>来源 IP 的取值顺序很关键</b>：网关在 nginx 后面，{@code remoteAddress}
 * 永远是 127.0.0.1，直接用它做限流等于「全站共用一个桶」。
 * 这里优先取 {@code X-Real-IP}（nginx 用 {@code $remote_addr} 覆盖写入，客户端伪造无效），
 * 其次取 {@code X-Forwarded-For} 的<b>最后一段</b>（由最近一跳 nginx 追加，
 * 而不是客户端可伪造的第一段），最后才回落到 remoteAddress。
 *
 * <p>顺序 {@code -90}：排在 AuthGlobalFilter(-100) 之后，才能拿到已注入的 X-User-Id。
 */
@Component
public class RateLimitGlobalFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RateLimitGlobalFilter.class);

    /** 统计窗口长度（秒）。 */
    private static final long WINDOW_SECONDS = 60L;
    /** 桶数量上限，防止被海量随机 IP 打爆内存。 */
    private static final int MAX_BUCKETS = 50_000;

    @Value("${ratelimit.enabled:true}")
    private boolean enabled;

    @Value("${ratelimit.login-per-minute:10}")
    private int loginPerMinute;

    @Value("${ratelimit.user-per-minute:300}")
    private int userPerMinute;

    @Value("${ratelimit.anon-per-minute:60}")
    private int anonPerMinute;

    /** key -> 当前窗口。用不可变对象 + compute 保证并发下的原子性。 */
    private final ConcurrentHashMap<String, Window> buckets = new ConcurrentHashMap<>();

    private record Window(long startSecond, int count) {
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!enabled) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        // 预检请求不占配额
        if ("OPTIONS".equals(request.getMethod().name())) {
            return chain.filter(exchange);
        }

        String path = request.getURI().getPath();
        String key;
        int limit;

        if (isLoginPath(path)) {
            key = "login:" + clientIp(exchange);
            limit = loginPerMinute;
        } else {
            // X-User-Id 由 AuthGlobalFilter 在鉴权通过后注入
            String userId = request.getHeaders().getFirst("X-User-Id");
            if (userId != null && !userId.isBlank()) {
                key = "user:" + userId;
                limit = userPerMinute;
            } else {
                key = "ip:" + clientIp(exchange);
                limit = anonPerMinute;
            }
        }

        if (tryAcquire(key, limit)) {
            return chain.filter(exchange);
        }

        log.warn("[ratelimit] blocked key={} path={} limit={}/min", key, path, limit);
        return tooMany(exchange, limit);
    }

    /**
     * 固定窗口计数：进入新窗口则重置为 1，同窗口内累加，超过阈值拒绝。
     * 用 {@code compute}（对单个 key 加锁）保证「读-判-写」的原子性。
     */
    private boolean tryAcquire(String key, int limit) {
        if (buckets.size() > MAX_BUCKETS) {
            evictExpired();
        }
        long nowSecond = System.currentTimeMillis() / 1000L;
        boolean[] acquired = {true};
        buckets.compute(key, (k, w) -> {
            if (w == null || nowSecond - w.startSecond() >= WINDOW_SECONDS) {
                return new Window(nowSecond, 1);
            }
            if (w.count() >= limit) {
                acquired[0] = false;
                return w;
            }
            return new Window(w.startSecond(), w.count() + 1);
        });
        return acquired[0];
    }

    /** 窗口过期即删除，避免内存随 IP 数量无限增长。 */
    private void evictExpired() {
        long nowSecond = System.currentTimeMillis() / 1000L;
        Iterator<Map.Entry<String, Window>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            if (nowSecond - it.next().getValue().startSecond() >= WINDOW_SECONDS) {
                it.remove();
            }
        }
    }

    private boolean isLoginPath(String path) {
        return path.endsWith("/auth/login") || path.endsWith("/auth/register");
    }

    /**
     * 取真实来源 IP。顺序见类注释：X-Real-IP > XFF 最后一段 > remoteAddress。
     */
    private String clientIp(ServerWebExchange exchange) {
        ServerHttpRequest request = exchange.getRequest();
        String realIp = request.getHeaders().getFirst("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        String xff = request.getHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] parts = xff.split(",");
            String last = parts[parts.length - 1].trim();
            if (!last.isEmpty()) {
                return last;
            }
        }
        InetSocketAddress addr = request.getRemoteAddress();
        return addr == null || addr.getAddress() == null
                ? "unknown"
                : addr.getAddress().getHostAddress();
    }

    private Mono<Void> tooMany(ServerWebExchange exchange, int limit) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().add(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        response.getHeaders().add(HttpHeaders.RETRY_AFTER, String.valueOf(WINDOW_SECONDS));
        byte[] body = ("{\"code\":429,\"message\":\"请求过于频繁，请稍后重试（当前配额 "
                + limit + " 次/分钟）\",\"data\":null}").getBytes(StandardCharsets.UTF_8);
        DataBuffer buffer = response.bufferFactory().wrap(body);
        return response.writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        // 晚于 AuthGlobalFilter(-100)：需要它注入的 X-User-Id
        return -90;
    }
}
