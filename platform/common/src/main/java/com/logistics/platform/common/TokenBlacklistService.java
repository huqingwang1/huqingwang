package com.logistics.platform.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import jakarta.annotation.PostConstruct;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JWT 吊销黑名单（#134）。
 *
 * 设计要点：
 * - 吊销状态需要跨 JVM 共享（网关鉴权与 user-service 改密可能在不同进程），
 *   因此用 MySQL 持久化（独立库 authdb），避免引入 Redis 依赖。
 * - 内存 ConcurrentHashMap 作为热路径缓存：鉴权逐请求校验时 O(1) 命中，
 *   DB 仅在「写入吊销」「启动时全量加载」「定时清理过期」时访问，不阻塞正常请求。
 * - 仅当 jwt.blacklist-enabled=true 时该 Bean 才生效，未开启的服务（如 order/notification 等）
 *   完全不触碰 authdb，互不干扰。
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "jwt.blacklist-enabled", havingValue = "true")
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
            // 降级：黑名单不可用不影响主流程，仅吊销失效
            System.err.println("[TokenBlacklist] init failed, revocation disabled: " + e.getMessage());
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

    /** 吊销某 jti，存活至令牌自身过期时间 expireAtMs。 */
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
            System.err.println("[TokenBlacklist] revoke failed: " + e.getMessage());
        }
    }

    /** 是否已吊销（过期条目视为未吊销并顺手清理）。 */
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
        // 内存未命中：回查 DB，覆盖「其它进程（如 user-service）吊销、本进程内存尚未同步」的场景
        return isRevokedInDb(jti);
    }

    /** DB 兜底查询：网关与 user-service 是独立 JVM，内存缓存不共享，必须回查共享表才能识别跨进程吊销。 */
    private boolean isRevokedInDb(String jti) {
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT expire_at FROM token_blacklist WHERE jti = ? AND expire_at > ?")) {
            ps.setString(1, jti);
            ps.setLong(2, System.currentTimeMillis());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    revoked.put(jti, rs.getLong(1)); // 回填本地缓存，避免重复 DB 查询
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
            // 清理失败下次再试，不影响主流程
        }
    }
}
