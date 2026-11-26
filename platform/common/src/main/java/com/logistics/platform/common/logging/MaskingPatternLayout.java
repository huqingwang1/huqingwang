package com.logistics.platform.common.logging;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * 在整行输出上做脱敏的 Layout。
 *
 * <p>与只在 {@code %msg} 上挂转换器相比，这一版覆盖的是 <b>最终落盘的整行文本</b>，
 * 因此连异常堆栈里携带的敏感信息（如 NumberFormatException 里回显的原始入参、
 * MyBatis/JDBC 异常里回显的 SQL 参数）也会被打码。
 *
 * <p>用法见 common 模块的 {@code logback-spring.xml}。
 */
public class MaskingPatternLayout extends PatternLayout {

    @Override
    public String doLayout(ILoggingEvent event) {
        return MaskingConverter.mask(super.doLayout(event));
    }
}
