package com.logistics.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 网关侧 JWT 吊销黑名单（#134）。
 *
 * 网关不依赖 common 模块（自带内联 JWT 解析），因此这里独立持有一份与
 * user-service 共享 authdb 的黑名单实现。逻辑与 common.TokenBlacklistService 一致：
 * - 内存 ConcurrentHashMap 作为热路径缓存，逐请求 O(1) 判定吊销；
 * - MySQL（authdb）持久化，保证跨 JVM（网关 + 各微服务）吊销状态一致；
 * - 启动加载全量、定时清理过期。
 */
@Component
public class TokenBlacklistService {

    @Value("${jwt.blacklist-jdbc-url:jdbc:mysql://127.0.0.1:3306/authdb?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true}")
    private String jdbcUrl;

    @Value("${jwt.blacklist-username:logistics}")
    private String username;

    @Value("${jwt.blacklist-password:CHANGE_ME_REDIS_PASSWORD}")
    private String password;

    private final Map<String, Long> revoked = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        try {
            ensureTable();
            loadAll();
        } catch (Exception e) {
            System.err.println("[Gateway-TokenBlacklist] init failed, revocation disabled: " + e.getMessage());
        }
    }

    private Connection conn() throws Exception {
        Class.forName("com.mysql.cj.jdbc.Driver");
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    private void ensureTable() throws Exception {
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS token_blacklist (" +
                             "jti VARCHAR(64) PRIMARY KEY, " +
                             "expire_at BIGINT NOT NULL, " +
                             "created_at BIGINT NOT NULL)")) {
            ps.execute();
        }
    }

    private void loadAll() throws Exception {
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement("SELECT jti, expire_at FROM token_blacklist");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                revoked.put(rs.getString(1), rs.getLong(2));
            }
        }
    }

    public void revoke(String jti, long expireAtMs) {
        if (jti == null) return;
        revoked.put(jti, expireAtMs);
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO token_blacklist (jti, expire_at, created_at) " +
                             "VALUES (?,?,?) ON DUPLICATE KEY UPDATE expire_at=VALUES(expire_at)")) {
            ps.setString(1, jti);
            ps.setLong(2, expireAtMs);
            ps.setLong(3, System.currentTimeMillis());
            ps.execute();
        } catch (Exception e) {
            System.err.println("[Gateway-TokenBlacklist] revoke failed: " + e.getMessage());
        }
    }

    public boolean isRevoked(String jti) {
        if (jti == null) return false;
        Long exp = revoked.get(jti);
        if (exp != null) {
            if (exp < System.currentTimeMillis()) {
                revoked.remove(jti);
                return false;
            }
            return true;
        }
        // 内存未命中：回查 DB，覆盖「user-service 改密吊销、网关内存尚未同步」的跨进程场景
        return isRevokedInDb(jti);
    }

    private boolean isRevokedInDb(String jti) {
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT expire_at FROM token_blacklist WHERE jti = ? AND expire_at > ?")) {
            ps.setString(1, jti);
            ps.setLong(2, System.currentTimeMillis());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    revoked.put(jti, rs.getLong(1));
                    return true;
                }
            }
        } catch (Exception e) {
            // DB 不可用时降级：无法确认吊销，按未吊销处理（不阻断正常请求）
        }
        return false;
    }

    @Scheduled(fixedDelay = 60000)
    public void cleanup() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Long>> it = revoked.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() < now) it.remove();
        }
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement("DELETE FROM token_blacklist WHERE expire_at < ?")) {
            ps.setLong(1, now);
            ps.execute();
        } catch (Exception ignored) {
        }
    }
}
