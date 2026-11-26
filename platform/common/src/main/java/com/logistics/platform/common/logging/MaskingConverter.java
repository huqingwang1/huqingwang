package com.logistics.platform.common.logging;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志脱敏转换器：把日志消息里的敏感信息打码后再落盘。
 *
 * <p>用法（logback-spring.xml）：
 * <pre>
 * &lt;conversionRule conversionWord="maskedMsg"
 *     converterClass="com.logistics.platform.common.logging.MaskingConverter"/&gt;
 * &lt;pattern&gt;... - %maskedMsg%n%ex&lt;/pattern&gt;
 * </pre>
 *
 * <p><b>为什么放在 common 模块</b>：所有微服务都依赖 common，一份实现 + 一份
 * logback-spring.xml 即可让全部服务统一生效，不必每个服务各写一套。
 *
 * <p><b>为什么要「默认就脱敏」而不是「记日志时自己记得打码」</b>：
 * 后者依赖每个开发者每次都写对，迟早会漏。放在输出管道上属于基础设施级兜底 ——
 * 即使将来有人误写成 {@code log.info("注册用户 {}", phone)}，落盘的仍是
 * {@code 138****5678}。
 *
 * <p>脱敏规则（覆盖本项目可能接触到的全部敏感字段）：
 * <table border="1">
 *   <tr><th>类型</th><th>原文</th><th>输出</th></tr>
 *   <tr><td>手机号</td><td>13812345678</td><td>138****5678</td></tr>
 *   <tr><td>身份证</td><td>110101199001011234</td><td>110101********1234</td></tr>
 *   <tr><td>JWT</td><td>eyJhbGciOi....xxxxx.yyyyy</td><td>eyJ***（整体替换）</td></tr>
 *   <tr><td>Bearer 令牌</td><td>Bearer eyJhbGci...</td><td>Bearer ***</td></tr>
 *   <tr><td>密码字段</td><td>"password":"Abc123!"</td><td>"password":"***"</td></tr>
 * </table>
 */
public class MaskingConverter extends ClassicConverter {

    /** JWT：三段 base64url，以 eyJ 开头（{"alg"...} 的 base64）。 */
    private static final Pattern JWT = Pattern.compile(
            "eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{4,}");

    /** Authorization: Bearer xxx。 */
    private static final Pattern BEARER = Pattern.compile(
            "(?i)(Bearer\\s+)[A-Za-z0-9._~+/-]{8,}=*");

    /** 中国大陆手机号：1[3-9] 开头共 11 位；前后不能紧邻数字/字母，避免误伤长数字串。 */
    private static final Pattern PHONE = Pattern.compile(
            "(?<![0-9A-Za-z])(1[3-9]\\d{9})(?![0-9A-Za-z])");

    /** 18 位身份证：保留前 6 位（地区）与后 4 位。 */
    private static final Pattern ID_CARD = Pattern.compile(
            "(?<!\\d)(\\d{6})\\d{8}(\\d{3}[0-9Xx])(?!\\d)");

    /** 形如 password=xxx / "password":"xxx" 的键值对。 */
    private static final Pattern PASSWORD_KV = Pattern.compile(
            "(?i)(\"?(?:password|passwd|pwd|secret|token)\"?\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,}&]+)");

    @Override
    public String convert(ILoggingEvent event) {
        return mask(event.getFormattedMessage());
    }

    /**
     * 纯函数式脱敏入口：便于单元测试直接调用，不依赖 Logback 运行时。
     */
    public static String mask(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String s = raw;

        // 顺序很重要：先处理 JWT/Bearer（长串），再处理手机号/身份证（定长数字），
        // 最后处理 key=value；否则 JWT 可能被密码规则先啃掉一半。
        s = JWT.matcher(s).replaceAll("eyJ***");
        s = BEARER.matcher(s).replaceAll("$1***");
        s = PHONE.matcher(s).replaceAll(m -> m.group(1).substring(0, 3) + "****" + m.group(1).substring(7));
        s = ID_CARD.matcher(s).replaceAll("$1********$2");
        // 带引号的值保留引号形态，避免把 JSON 改成非法结构（"password":"x" -> "password":"***"）
        s = PASSWORD_KV.matcher(s).replaceAll(m -> {
            String v = m.group(2);
            if (v.length() >= 2) {
                char q = v.charAt(0);
                if ((q == '"' || q == '\'') && v.charAt(v.length() - 1) == q) {
                    return m.group(1) + q + "***" + q;
                }
            }
            return m.group(1) + "***";
        });
        return s;
    }
}
