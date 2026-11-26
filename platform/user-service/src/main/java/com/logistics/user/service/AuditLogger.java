package com.logistics.user.service;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计日志（安全审计）落库组件。
 *
 * <p><b>为什么需要它</b>：应用日志是「给排障看的」，会被轮转、会被冲掉、格式自由；
 * 审计日志是「给追溯看的」，需要结构化、可查询、不可随意篡改。
 * 安全事件（登录成功/失败、验证码被拒、后台敏感操作）必须落到独立的表里，
 * 将来出事能回答三个问题：<b>谁、在什么时候、对什么做了什么</b>。
 *
 * <p>实现上与项目既有的 {@code TokenBlacklistService} 保持同一套风格：
 * 直接用 JDBC 连 authdb，不引入 JPA/ORM，避免为一张审计表拖入实体映射的复杂度。
 *
 * <p><b>失败不阻塞主流程</b>：审计写入异常只记警告，绝不让「登录」因为
 * 「审计表写不进去」而失败 —— 可用性优先，这也是审计组件常见的取舍。
 */
@Component
public class AuditLogger {

    private static final Logger log = LoggerFactory.getLogger(AuditLogger.class);

    /** 复用黑名单那套 MySQL 连接参数，避免新增一套配置。 */
    @Value("${audit.jdbc-url:${jwt.blacklist-jdbc-url:jdbc:mysql://127.0.0.1:3306/authdb?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true}}")
    private String jdbcUrl;

    @Value("${audit.username:${jwt.blacklist-username:logistics}}")
    private String username;

    @Value("${audit.password:${jwt.blacklist-password:}}")
    private String password;

    @Value("${audit.enabled:true}")
    private boolean enabled;

    private volatile boolean ready = false;

    @PostConstruct
    public void init() {
        if (!enabled) {
            log.info("[audit] 审计日志已关闭（audit.enabled=false）");
            return;
        }
        try (Connection c = connect()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS audit_log (" +
                            "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                            "ts DATETIME(3) NOT NULL, " +
                            "action VARCHAR(64) NOT NULL, " +
                            "actor VARCHAR(64) NULL, " +
                            "result VARCHAR(16) NOT NULL, " +
                            "ip VARCHAR(64) NULL, " +
                            "detail VARCHAR(512) NULL, " +
                            "KEY idx_audit_ts (ts), " +
                            "KEY idx_audit_actor (actor), " +
                            "KEY idx_audit_action (action)" +
                            ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
                ps.execute();
            }
            ready = true;
            log.info("[audit] 审计表就绪");
        } catch (Exception e) {
            log.warn("[audit] 审计表初始化失败，审计写入将被跳过: {}", e.getMessage());
        }
    }

    /**
     * 记录一条审计事件。
     *
     * @param action 动作标识，如 LOGIN_SUCCESS / LOGIN_FAILED / CAPTCHA_REJECTED / REGISTER
     * @param actor  操作者用户名（匿名时可为 IP 或 null）
     * @param result SUCCESS / FAILED
     * @param ip     来源 IP
     * @param detail 补充说明（不得包含密码等敏感明文；本字段会经日志脱敏链路处理）
     */
    public void record(String action, String actor, String result, String ip, String detail) {
        if (!enabled || !ready) {
            return;
        }
        try (Connection c = connect();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO audit_log (ts, action, actor, result, ip, detail) VALUES (?,?,?,?,?,?)")) {
            ps.setTimestamp(1, new Timestamp(System.currentTimeMillis()));
            ps.setString(2, cut(action, 64));
            ps.setString(3, cut(actor, 64));
            ps.setString(4, cut(result, 16));
            ps.setString(5, cut(ip, 64));
            ps.setString(6, cut(detail, 512));
            ps.executeUpdate();
        } catch (Exception e) {
            // 审计失败不影响业务
            log.warn("[audit] 写入失败 action={} actor={} err={}", action, actor, e.getMessage());
        }
    }

    /**
     * 查询最近审计事件（供管理端审计页面使用）。
     */
    public List<Map<String, Object>> recent(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!enabled || !ready) {
            return out;
        }
        int safeLimit = Math.max(1, Math.min(limit, 500));
        try (Connection c = connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, ts, action, actor, result, ip, detail FROM audit_log ORDER BY id DESC LIMIT ?")) {
            ps.setInt(1, safeLimit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", rs.getLong("id"));
                    row.put("ts", rs.getTimestamp("ts") == null ? null : rs.getTimestamp("ts").toString());
                    row.put("action", rs.getString("action"));
                    row.put("actor", rs.getString("actor"));
                    row.put("result", rs.getString("result"));
                    row.put("ip", rs.getString("ip"));
                    row.put("detail", rs.getString("detail"));
                    out.add(row);
                }
            }
        } catch (Exception e) {
            log.warn("[audit] 查询失败: {}", e.getMessage());
        }
        return out;
    }

    /** 统计各动作数量，便于在页面上看「哪类安全事件最多」。 */
    public List<Map<String, Object>> stats() {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!enabled || !ready) {
            return out;
        }
        try (Connection c = connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT action, COUNT(*) AS cnt FROM audit_log GROUP BY action ORDER BY cnt DESC LIMIT 20")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("action", rs.getString("action"));
                    row.put("count", rs.getLong("cnt"));
                    out.add(row);
                }
            }
        } catch (Exception e) {
            log.warn("[audit] 统计失败: {}", e.getMessage());
        }
        return out;
    }

    private Connection connect() throws Exception {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
