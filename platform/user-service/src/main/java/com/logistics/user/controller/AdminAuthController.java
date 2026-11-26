package com.logistics.user.controller;

import com.logistics.platform.common.Result;
import com.logistics.user.service.AuditLogger;
import com.logistics.user.service.CaptchaGuard;
import com.logistics.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端独立鉴权入口。
 * 与用户端 /auth/** 完全隔离：独立路径 /admin/auth/login、独立 token（X-Admin-Roles）、
 * 仅 ADMIN 角色可登录（UserService.adminLogin 内部校验）。
 *
 * 之所以单独立一个控制器而不是复用 AuthController：
 * AuthController 类级别 @RequestMapping("/auth") 会把方法路径拼成 /auth/xxx，
 * 无法表达「/admin/auth/login」这个对外约定路径（网关白名单、前端均按此路径调用）。
 */
@RestController
@RequestMapping("/admin/auth")
public class AdminAuthController {

    @Autowired
    private UserService userService;

    @Autowired
    private CaptchaGuard captchaGuard;

    @Autowired
    private AuditLogger audit;

    @PostMapping("/login")
    public Result<String> adminLogin(@Valid @RequestBody AuthController.LoginReq req, HttpServletRequest http) {
        String ip = AuthController.clientIp(http);
        // 管理端是高价值入口，同样强制人机校验（开关与用户端共用）
        try {
            captchaGuard.check(req.username, req.captchaId, req.captchaCode);
        } catch (RuntimeException e) {
            audit.record("CAPTCHA_REJECTED", req.username, "FAILED", ip, "admin-login");
            throw e;
        }
        try {
            String token = userService.adminLogin(req.username, req.password);
            audit.record("ADMIN_LOGIN_SUCCESS", req.username, "SUCCESS", ip, null);
            return Result.success(token);
        } catch (RuntimeException e) {
            audit.record("ADMIN_LOGIN_FAILED", req.username, "FAILED", ip, e.getMessage());
            throw e;
        }
    }
}