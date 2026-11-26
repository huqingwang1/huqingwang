package com.logistics.platform.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记写接口需要幂等保护。
 * 客户端在请求头携带 {@link HeaderConstants#IDEMPOTENCY}（Idempotency-Key），
 * 重复提交携带相同值将直接返回首次结果，避免弱网下重复下单/重复扣款。
 *
 * <p>示例：
 * <pre>
 *   &#64;Idempotent
 *   &#64;PostMapping
 *   public Result&lt;?&gt; create(...) { ... }
 * </pre>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Idempotent {

    /** 幂等结果缓存时长（毫秒），默认 30 分钟。 */
    long ttlMillis() default 30 * 60 * 1000;
}
