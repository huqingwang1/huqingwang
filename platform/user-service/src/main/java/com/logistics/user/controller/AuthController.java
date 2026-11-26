package com.logistics.user.controller;

import com.logistics.platform.common.Result;
import com.logistics.user.service.AuditLogger;
import com.logistics.user.service.CaptchaGuard;
import com.logistics.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 鉴权接口：注册 / 登录（签发 JWT）。Gateway 白名单已放行 /auth/**。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    @Autowired
    private UserService userService;

    @Autowired
    private CaptchaGuard captchaGuard;

    @Autowired
    private AuditLogger audit;

    @PostMapping("/register")
    public Result<Long> register(@Valid @RequestBody RegisterReq req, HttpServletRequest http) {
        String ip = clientIp(http);
        // 注册同样要过验证码：否则可被脚本批量刷号
        try {
            captchaGuard.check(req.username, req.captchaId, req.captchaCode);
        } catch (RuntimeException e) {
            audit.record("CAPTCHA_REJECTED", req.username, "FAILED", ip, "register");
            throw e;
        }
        try {
            Long id = userService.register(req.username, req.password, req.phone);
            audit.record("REGISTER", req.username, "SUCCESS", ip, null);
            return Result.success(id);
        } catch (RuntimeException e) {
            audit.record("REGISTER", req.username, "FAILED", ip, e.getMessage());
            throw e;
        }
    }

    @PostMapping("/login")
    public Result<String> login(@Valid @RequestBody LoginReq req, HttpServletRequest http) {
        String ip = clientIp(http);
        // 先验人机再验口令，避免暴力破解直接打到密码校验
        try {
            captchaGuard.check(req.username, req.captchaId, req.captchaCode);
        } catch (RuntimeException e) {
            audit.record("CAPTCHA_REJECTED", req.username, "FAILED", ip, "login");
            throw e;
        }
        try {
            String token = userService.login(req.username, req.password);
            audit.record("LOGIN_SUCCESS", req.username, "SUCCESS", ip, null);
            return Result.success(token);
        } catch (RuntimeException e) {
            audit.record("LOGIN_FAILED", req.username, "FAILED", ip, e.getMessage());
            throw e;
        }
    }

    /** 取真实来源 IP：nginx 覆盖写入的 X-Real-IP 优先，其次 remoteAddr。 */
    static String clientIp(HttpServletRequest http) {
        String ip = http.getHeader("X-Real-IP");
        if (ip == null || ip.isBlank()) {
            ip = http.getRemoteAddr();
        }
        return ip;
    }

    /**
     * 管理端独立登录入口（Gateway 白名单已放行 /admin/auth/login）。
     * 仅 ADMIN 角色可登录，否则 403。前端存于独立的 admin-token，与用户端 token 隔离。
     */
    @PostMapping("/admin/login")
    public Result<String> adminLogin(@Valid @RequestBody LoginReq req) {
        String token = userService.adminLogin(req.username, req.password);
        return Result.success(token);
    }

    public static class RegisterReq {
        @NotBlank public String username;
        @NotBlank public String password;
        @NotBlank public String phone;
        /** 验证码 id（GET /auth/captcha 返回）；未开启强制校验时可为空。 */
        public String captchaId;
        /** 用户输入的验证码字符。 */
        public String captchaCode;
    }

    public static class LoginReq {
        @NotBlank public String username;
        @NotBlank public String password;
        /** 验证码 id（GET /auth/captcha 返回）；未开启强制校验时可为空。 */
        public String captchaId;
        /** 用户输入的验证码字符。 */
        public String captchaCode;
    }
}
