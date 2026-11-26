package com.logistics.platform.common;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * JWT 工具：签发 / 解析。Gateway 与 user-service 共用同一 secret。
 *
 * 安全加固（#134）：
 * - 默认有效期由 1440 分钟（24h）缩短为 120 分钟（2h），降低令牌被盗用后的暴露窗口；
 * - 每个令牌携带唯一 jti（JWT ID），用于「登出 / 改密」时的服务端吊销（黑名单）。
 */
@Component
public class JwtUtil {

    @Value("${jwt.secret:CHANGE_ME_JWT_SECRET_32BYTES_MINIMUM}")
    private String secret;

    @Value("${jwt.expire-minutes:120}")
    private long expireMinutes;

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String generate(Long userId, String username, String roles) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("username", username);
        claims.put("roles", roles);
        claims.put("jti", UUID.randomUUID().toString());
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claims(claims)
                .issuedAt(new Date(now))
                .expiration(new Date(now + expireMinutes * 60 * 1000))
                .signWith(key())
                .compact();
    }

    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public Long getUserId(String token) {
        return Long.valueOf(parse(token).getSubject());
    }

    /** 取令牌唯一标识 jti（用于吊销黑名单）。 */
    public String getJti(String token) {
        return parse(token).get("jti", String.class);
    }

    /** 取令牌过期时间（毫秒时间戳）；吊销时作为黑名单条目的存活截止时间。 */
    public long getExpiration(String token) {
        return parse(token).getExpiration().getTime();
    }
}
