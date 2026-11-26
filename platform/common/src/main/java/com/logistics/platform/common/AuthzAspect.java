package com.logistics.platform.common;

import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 角色校验切面：拦截 @AdminOnly / @AgentOnly 标记的方法。
 *
 * 安全模型（根治「下游盲信网关注入头」）：
 *   - 不再读取网关注入的 X-User-Roles 头（该头仅用于业务透传，不可作为鉴权依据）；
 *   - 改为直接从 Authorization: Bearer <jwt> 取出 JWT，用本服务持有的 JWT_SECRET
 *     自行验签，从 claims 中解析 roles。签名/过期校验失败一律视为无权限。
 *   这样即便有人能触达内网端口并伪造 X-User-Roles 头，没有合法私钥签名的
 *   JWT 也无法通过 @AdminOnly / @AgentOnly 端点。
 */
@Aspect
@Component
public class AuthzAspect {

    @Autowired
    private JwtUtil jwtUtil;

    @Before("@annotation(com.logistics.platform.common.AdminOnly)")
    public void checkAdmin(JoinPoint joinPoint) {
        Claims claims = verifyToken();
        String roles = (String) claims.get("roles");
        if (roles == null || !roles.contains("ADMIN")) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
    }

    @Before("@annotation(com.logistics.platform.common.AgentOnly)")
    public void checkAgent(JoinPoint joinPoint) {
        Claims claims = verifyToken();
        String roles = (String) claims.get("roles");
        if (roles == null || (!roles.contains("ADMIN") && !roles.contains("AGENT"))) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
    }

    /**
     * 从 Authorization 头取出 JWT 并验签。无 token / 格式错 / 验签失败 → 直接 FORBIDDEN。
     * 注意：网关转发请求时会保留原始 Authorization 头，因此下游可独立验签。
     */
    private Claims verifyToken() {
        HttpServletRequest req = currentRequest();
        String auth = req.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth == null || !auth.startsWith("Bearer ")) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        try {
            return jwtUtil.parse(auth.substring(7));
        } catch (Exception e) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
    }

    private HttpServletRequest currentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "无法获取请求上下文");
        }
        return attrs.getRequest();
    }
}
