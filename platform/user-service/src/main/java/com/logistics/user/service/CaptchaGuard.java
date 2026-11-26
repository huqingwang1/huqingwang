package com.logistics.user.service;

import com.logistics.platform.common.BizException;
import com.logistics.platform.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 验证码校验闸门：把「是否强制校验」这个开关从业务代码里抽出来。
 *
 * <p>为什么要开关：验证码会改登录接口的入参，如果先部署后端再部署前端，
 * 中间这段时间用户是登不进去的。所以策略是——
 * <ol>
 *   <li>后端先以 {@code security.captcha.enforce=false} 上线（登录照旧可用）；</li>
 *   <li>前端带上验证码字段上线；</li>
 *   <li>再把环境变量 {@code SECURITY_CAPTCHA_ENFORCE=true} 打开并重启，切换为强制校验。</li>
 * </ol>
 * 整个过程没有「登录中断」窗口，出问题也能立刻改回 false。
 */
@Component
public class CaptchaGuard {

    private static final Logger log = LoggerFactory.getLogger(CaptchaGuard.class);

    /** 默认关闭强制校验，由部署流程通过环境变量显式开启。 */
    @Value("${security.captcha.enforce:false}")
    private boolean enforce;

    @Autowired
    private CaptchaService captchaService;

    public boolean isEnforced() {
        return enforce;
    }

    /**
     * 强制模式下校验验证码，失败抛 {@link BizException}（400）。
     * 非强制模式直接放行，便于灰度。
     */
    public void check(String captchaId, String captchaCode) {
        check(null, captchaId, captchaCode);
    }

    /**
     * 带账号上下文的校验：失败时记一条审计日志，便于识别撞库/爆破来源。
     * 这里只记用户名与结论，绝不记密码；手机号等敏感字段由日志层统一脱敏。
     */
    public void check(String username, String captchaId, String captchaCode) {
        if (!enforce) {
            return;
        }
        if (!captchaService.verify(captchaId, captchaCode)) {
            log.warn("[auth] captcha-rejected user={} captchaId={}", username == null ? "-" : username,
                    captchaId == null ? "-" : captchaId);
            throw new BizException(ErrorCode.PARAM_INVALID, "验证码错误或已过期，请点击图片刷新后重试");
        }
    }
}
