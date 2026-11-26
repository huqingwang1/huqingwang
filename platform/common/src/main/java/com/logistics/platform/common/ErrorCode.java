package com.logistics.platform.common;

import lombok.Getter;

/**
 * 统一错误码。前端据此翻译成用户可读文案，后端据此返回 Result。
 * 与《两端分离架构设计》第 5 节「异常处理策略」的错误码表一一对应。
 */
@Getter
public enum ErrorCode {

    SUCCESS(200, "ok"),
    PARAM_INVALID(400, "参数校验失败"),
    UNAUTHORIZED(401, "未登录或 token 无效"),
    FORBIDDEN(403, "无权限访问"),
    NOT_FOUND(404, "资源不存在"),
    RATE_LIMITED(429, "请求过于频繁，请稍后重试"),
    SYSTEM_ERROR(500, "系统异常");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
