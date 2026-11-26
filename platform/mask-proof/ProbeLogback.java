import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.status.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;

/**
 * 离线加载 logback-spring.xml 并打印所有 WARN/ERROR 状态，
 * 用来在部署前确认配置能被 Logback 正确解析（避免再到线上试错）。
 */
public class ProbeLogback {
    public static void main(String[] args) throws Exception {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        JoranConfigurator cfg = new JoranConfigurator();
        cfg.setContext(ctx);
        ctx.reset();
        cfg.doConfigure(new File(args[0]));

        System.out.println("---- 配置状态（仅 WARN/ERROR）----");
        int bad = 0;
        for (Status s : ctx.getStatusManager().getCopyOfStatusList()) {
            if (s.getLevel() >= Status.WARN) {
                bad++;
                System.out.println("[" + s.getLevel() + "] " + s.getMessage()
                        + (s.getThrowable() != null ? " || " + s.getThrowable() : ""));
            }
        }
        if (bad == 0) {
            System.out.println("(无告警，配置解析正常)");
        }

        System.out.println("---- 实际输出一行（观察脱敏效果）----");
        Logger log = LoggerFactory.getLogger(ProbeLogback.class);
        log.info("注册成功 phone=13812345678 idcard=110101199001011234 password=Abc123! ok");
        log.info("Authorization: Bearer eyJhbGciOiJIUzUxMiJ9.eyJzdWIiOiIxNiJ9.abcdefghij");
        log.warn("[auth] captcha-rejected user=trauser02 captchaId=x");

        System.exit(bad > 0 ? 2 : 0);
    }
}
