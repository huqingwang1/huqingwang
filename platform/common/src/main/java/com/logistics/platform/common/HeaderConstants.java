package com.logistics.platform.common;

/**
 * 跨端约定的请求头常量。用户端与客户端、网关与下游服务均以此为准。
 * 对应《两端分离架构设计》第 4 节「权限控制」与第 3 节「通信机制」。
 */
public final class HeaderConstants {

    /** 网关解析 JWT 后注入的当前用户 ID（下游禁止信任前端传入的 userId）。 */
    public static final String USER_ID = "X-User-Id";

    /** 网关注入的角色串，如 "USER" 或 "USER,ADMIN"。 */
    public static final String USER_ROLES = "X-User-Roles";

    /** 网关注入的用户名。 */
    public static final String USER_NAME = "X-User-Name";

    /** 写接口幂等键：客户端生成，重复提交携带相同值可去重。 */
    public static final String IDEMPOTENCY = "Idempotency-Key";

    /** API 版本头（建议）。 */
    public static final String API_VERSION = "Api-Version";

    private HeaderConstants() {
    }
}
