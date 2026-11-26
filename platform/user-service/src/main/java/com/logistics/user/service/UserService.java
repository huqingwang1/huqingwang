package com.logistics.user.service;

import com.logistics.platform.common.BizException;
import com.logistics.platform.common.ErrorCode;
import com.logistics.platform.common.Result;
import com.logistics.platform.common.JwtUtil;
import com.logistics.platform.common.TokenBlacklistService;
import com.logistics.user.entity.User;
import com.logistics.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.util.Arrays;

@Service
public class UserService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private LoginAttemptService loginAttempt;

    /** 令牌吊销黑名单（#134）：未开启 jwt.blacklist-enabled 时为 null，吊销静默跳过。 */
    @Autowired(required = false)
    private TokenBlacklistService blacklist;

    /** 聚合统计用：跨服务调用 */
    @Autowired
    private RestTemplate restTemplate;

    @Value("${order.service-url:http://127.0.0.1:8083}")
    private String orderUrl;
    @Value("${ticket.service-url:http://127.0.0.1:8088}")
    private String ticketUrl;
    @Value("${notification.service-url:http://127.0.0.1:8085}")
    private String notificationUrl;

    /** 管理员用户名列表（逗号分隔），命中者自动拥有 ADMIN 角色。配置项 app.admin-usernames。 */
    @Value("${app.admin-usernames:}")
    private String adminUsernames;

    /** 客服用户名列表（逗号分隔），命中者自动拥有 AGENT 角色。配置项 app.agent-usernames。 */
    @Value("${app.agent-usernames:}")
    private String agentUsernames;

    @Transactional
    public Long register(String username, String password, String phone) {
        validateUsername(username);
        if (isReserved(username)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "该用户名为系统保留名，不可注册");
        }
        validatePassword(password, username);
        validatePhone(phone);
        if (userRepository.findByUsername(username).isPresent()) {
            throw new BizException("用户名已存在");
        }
        User u = new User();
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode(password));
        u.setRoles(resolveRoles(username, "USER"));
        u.setPhone(phone);
        return userRepository.save(u).getId();
    }

    /** 登录成功返回 JWT */
    public String login(String username, String password) {
        validateUsername(username);
        if (loginAttempt.isBlocked(username)) {
            throw new BizException(ErrorCode.FORBIDDEN,
                    "登录失败次数过多，账号已临时锁定，请 15 分钟后再试");
        }
        User u = userRepository.findByUsername(username)
                .orElseThrow(() -> new BizException("用户不存在"));
        if (!passwordEncoder.matches(password, u.getPassword())) {
            loginAttempt.recordFailure(username);
            throw new BizException("密码错误");
        }
        loginAttempt.recordSuccess(username);
        return jwtUtil.generate(u.getId(), u.getUsername(), resolveRoles(username, u.getRoles()));
    }

    /**
     * 管理端独立登录入口：仅允许拥有 ADMIN 角色的用户登录。
     * 与用户端 login() 完全隔离 —— 即便密码正确，非管理员也会返回 403，
     * 从而保证「管理端鉴权体系与用户端完全隔离」。
     */
    public String adminLogin(String username, String password) {
        validateUsername(username);
        if (loginAttempt.isBlocked(username)) {
            throw new BizException(ErrorCode.FORBIDDEN,
                    "登录失败次数过多，账号已临时锁定，请 15 分钟后再试");
        }
        User u = userRepository.findByUsername(username)
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED, "用户不存在"));
        if (!passwordEncoder.matches(password, u.getPassword())) {
            loginAttempt.recordFailure(username);
            throw new BizException(ErrorCode.UNAUTHORIZED, "密码错误");
        }
        String roles = resolveRoles(username, u.getRoles());
        if (!roles.contains("ADMIN") && !roles.contains("AGENT")) {
            throw new BizException(ErrorCode.FORBIDDEN, "该账号无管理端权限");
        }
        loginAttempt.recordSuccess(username);
        // 签发「管理端」JWT（roles 含 ADMIN）；与用户端 token 同格式但来源不同入口
        return jwtUtil.generate(u.getId(), u.getUsername(), roles);
    }

    /**
     * 用户名是否为系统保留名（命中 app.admin-usernames 或 app.agent-usernames）。
     * 保留名仅允许由启动时 DataSeeder 创建，禁止开放注册抢占，杜绝「谁先注册谁就是管理员」的竞态提权。
     */
    private boolean isReserved(String username) {
        for (String list : new String[]{adminUsernames, agentUsernames}) {
            if (list != null && !list.isBlank()) {
                for (String n : list.split(",")) {
                    if (n.trim().equalsIgnoreCase(username)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 解析角色：用户名命中 app.admin-usernames → 补 ADMIN；命中 app.agent-usernames → 补 AGENT。
     * 两类角色独立判断、幂等追加，互不影响。
     */
    private String resolveRoles(String username, String base) {
        String roles = base;
        if (adminUsernames != null && !adminUsernames.isBlank()
                && Arrays.stream(adminUsernames.split(",")).map(String::trim)
                        .anyMatch(u -> u.equalsIgnoreCase(username))
                && !roles.contains("ADMIN")) {
            roles = roles.isBlank() ? "ADMIN" : roles + ",ADMIN";
        }
        if (agentUsernames != null && !agentUsernames.isBlank()
                && Arrays.stream(agentUsernames.split(",")).map(String::trim)
                        .anyMatch(u -> u.equalsIgnoreCase(username))
                && !roles.contains("AGENT")) {
            roles = roles.isBlank() ? "AGENT" : roles + ",AGENT";
        }
        return roles;
    }

    // ---- 账号规范校验（与前端规则保持一致，#133 强化口令策略）----
    /**
     * 用户名：字母开头，4-20 位，仅含字母/数字/下划线。
     * 放宽原「仅纯英文」限制（原规则反而导致 testreg2026 这类合理用户名被拒）。
     */
    private void validateUsername(String s) {
        if (s == null || !s.matches("^[a-zA-Z][a-zA-Z0-9_]{3,19}$")) {
            throw new BizException("用户名需 4-20 位，字母开头，仅含字母/数字/下划线");
        }
    }

    /** 常见弱口令黑名单（小写比对）。 */
    private static final java.util.Set<String> WEAK_PASSWORDS = java.util.Set.of(
            "password", "123456", "12345678", "123456789", "qwerty", "abc123",
            "password1", "111111", "000000", "admin123", "root123", "letmein",
            "iloveyou", "admin", "administrator", "welcome", "passw0rd", "qwerty123"
    );

    /**
     * 强口令策略（#133）：
     * - 长度 8-64；
     * - 大小写字母 / 数字 / 特殊符号 四类中至少包含 3 类；
     * - 不得为常见弱口令；
     * - 不得包含用户名（不区分大小写）。
     */
    private void validatePassword(String s, String username) {
        if (s == null || s.length() < 8 || s.length() > 64) {
            throw new BizException(ErrorCode.PARAM_INVALID, "密码长度需为 8-64 位");
        }
        int kinds = 0;
        if (s.matches(".*[a-z].*")) kinds++;
        if (s.matches(".*[A-Z].*")) kinds++;
        if (s.matches(".*\\d.*")) kinds++;
        if (s.matches(".*[^a-zA-Z0-9].*")) kinds++;
        if (kinds < 3) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "密码需同时包含大小写字母、数字、特殊符号中的至少 3 类");
        }
        if (WEAK_PASSWORDS.contains(s.toLowerCase())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "该密码过于常见，请更换");
        }
        if (username != null && !username.isBlank()
                && s.toLowerCase().contains(username.toLowerCase())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "密码不能包含用户名");
        }
    }

    private void validatePhone(String s) {
        if (s == null || !s.matches("^1\\d{10}$")) {
            throw new BizException("手机号格式不正确，需以 1 开头且为 11 位");
        }
    }

    public User load(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BizException("用户不存在"));
    }

    /**
     * 用户端：修改 phone / 改密。
     * - 改密必须提供 oldPassword 且匹配当前 BCrypt；
     * - 仅英文用户名规则沿用 register 时校验；
     * - username/roles 一律不允许改。
     */
    @Transactional
    public User updateMe(Long userId, String authz,
                         com.logistics.user.controller.UserController.UpdateMeReq req) {
        User u = load(userId);

        if (req.phone != null && !req.phone.isBlank()) {
            validatePhone(req.phone);
            u.setPhone(req.phone);
        }
        if (req.newPassword != null && !req.newPassword.isBlank()) {
            validatePassword(req.newPassword, u.getUsername());
            if (req.oldPassword == null || req.oldPassword.isBlank()
                    || !passwordEncoder.matches(req.oldPassword, u.getPassword())) {
                throw new BizException(ErrorCode.PARAM_INVALID, "原密码不正确");
            }
            u.setPassword(passwordEncoder.encode(req.newPassword));
            // 改密即吊销当前 token：旧令牌立即失效，强制重新登录（#134）
            revokeCurrentToken(authz);
        }
        return userRepository.save(u);
    }

    /** 从 Authorization 头解析 jti 并加入吊销黑名单（过期时间沿用令牌自身 exp）。 */
    private void revokeCurrentToken(String authz) {
        if (authz == null || !authz.startsWith("Bearer ") || blacklist == null) return;
        try {
            String token = authz.substring(7);
            String jti = jwtUtil.getJti(token);
            if (jti != null) {
                blacklist.revoke(jti, jwtUtil.getExpiration(token));
            }
        } catch (Exception ignored) {
            // 解析失败不影响改密主流程
        }
    }

    /**
     * 用户端聚合：调用其它服务获取数字。
     *
     * 【关键】下游 order / ticket 的统计接口用 @RequestHeader("X-User-Id") 取用户，
     * 这个头正常由 Gateway 注入；服务间直连（RestTemplate）没有网关，
     * 必须自己带上 X-User-Id，否则下游抛
     * "Required request header 'X-User-Id' ... is not present" → 被 catch 吞掉 → 页面显示 0。
     */
    public java.util.Map<String, Long> stats(Long userId) {
        java.util.Map<String, Long> m = new java.util.HashMap<>();
        m.put("orders", 0L);
        m.put("tickets", 0L);
        m.put("unread", 0L);

        m.put("orders", asLong(countOf(orderUrl + "/orders/_count?userId=" + userId, userId, 0L)));
        m.put("tickets", asLong(countOf(ticketUrl + "/tickets/_count?userId=" + userId, userId, 0L)));

        java.util.Map<String, Object> unreadMap = countMapOf(
                notificationUrl + "/notifications/my/unread-count?userId=" + userId, userId);
        m.put("unread", asLong(unreadMap.get("unread")));
        return m;
    }

    /**
     * 调用下游统计接口并取 data 字段。失败降级为 defaultVal，不抛异常。
     *
     * 【注意】必须用 Result.class（原始类型）拿响应：若用 ParameterizedTypeReference&lt;Result&lt;Long&gt;&gt;，
     * 反序列化时 data 会变成 Integer/Long 包装类型，与预期类型不匹配时下面直接降级 0。
     * 这里统一按 Map 解析再手动转数字，最稳。
     */
    private Object countOf(String url, Long userId, Object defaultVal) {
        try {
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            // 服务间直连没有网关，下游鉴权靠这个头
            headers.set("X-User-Id", String.valueOf(userId));
            org.springframework.http.HttpEntity<Void> req = new org.springframework.http.HttpEntity<>(headers);
            org.springframework.http.ResponseEntity<java.util.Map> resp = restTemplate.exchange(
                    url, org.springframework.http.HttpMethod.GET, req, java.util.Map.class);
            java.util.Map<?, ?> body = resp.getBody();
            if (body == null) return defaultVal;
            Object data = body.get("data");
            return data == null ? defaultVal : data;
        } catch (Exception e) {
            // 降级为 0：统计是展示型数据，不能因下游故障让整个个人中心打不开。
            // ⚠️ 必须打日志，否则线上出现「统计一直是 0」时无从查起（历史上就踩过这个坑）。
            org.slf4j.LoggerFactory.getLogger(UserService.class)
                    .warn("[stats] 调用下游统计接口失败，降级为 0: url={} err={}", url, e.toString());
            return defaultVal;
        }
    }

    /** 从下游返回体中取 Map 字段（如 unread-count 返回 {"unread": n}）。 */
    @SuppressWarnings("unchecked")
    private java.util.Map<String, Object> countMapOf(String url, Long userId) {
        Object o = countOf(url, userId, null);
        return o instanceof java.util.Map ? (java.util.Map<String, Object>) o : java.util.Map.of();
    }

    private Long asLong(Object o) {
        if (o == null) return 0L;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(o));
        } catch (Exception e) {
            return 0L;
        }
    }
}
