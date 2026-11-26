package com.logistics.user.controller;

import com.logistics.platform.common.Result;
import com.logistics.user.service.CaptchaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 图形验证码接口。
 *
 * <p>对外路径 {@code GET /api/auth/captcha}（网关 StripPrefix=1 后到本服务的 /auth/captcha）。
 * 该路径已加入网关白名单 —— 验证码本身就是为了在「未登录」时挡住暴力破解，
 * 如果要求带 token 才能取图就自相矛盾了。
 *
 * <p>返回体：
 * <pre>{ "id": "32位hex", "image": "data:image/png;base64,...", "expireSeconds": 120 }</pre>
 * 前端把 id 与用户输入的字符一起回传登录接口，由 {@link com.logistics.user.service.CaptchaGuard} 校验。
 */
@RestController
@RequestMapping("/auth")
public class CaptchaController {

    @Autowired
    private CaptchaService captchaService;

    @GetMapping("/captcha")
    public Result<CaptchaService.Captcha> captcha() {
        return Result.success(captchaService.newCaptcha());
    }
}
