package com.logistics.platform.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记接口需要管理员（ADMIN）角色。
 * 切面读取网关注入的 {@link HeaderConstants#USER_ROLES} 头进行校验，
 * 等价于 Spring Security 的 &#64;PreAuthorize("hasRole('ADMIN')")，
 * 但适配本项目「网关注入角色头、下游无 SecurityContext」的鉴权模型。
 *
 * <p>示例：
 * <pre>
 *   &#64;AdminOnly
 *   &#64;GetMapping("/dashboard")
 *   public Result&lt;?&gt; dashboard() { ... }
 * </pre>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AdminOnly {
}
