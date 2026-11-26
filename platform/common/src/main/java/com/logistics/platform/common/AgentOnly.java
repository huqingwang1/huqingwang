package com.logistics.platform.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记接口需要管理员（ADMIN）或客服（AGENT）角色。
 * 用于工单处理等「运营 / 客服」类后台操作：ADMIN 与 AGENT 均可访问，
 * 但普通 USER 不可访问。切面读取网关注入的 {@link HeaderConstants#USER_ROLES} 头进行校验。
 *
 * <p>与 {@link AdminOnly} 的关系：
 * <ul>
 *   <li>{@link AdminOnly} —— 仅 ADMIN（系统管理：知识库、用户、支付等）</li>
 *   <li>{@link AgentOnly} —— ADMIN 或 AGENT（客服工单处理）</li>
 * </ul>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AgentOnly {
}
