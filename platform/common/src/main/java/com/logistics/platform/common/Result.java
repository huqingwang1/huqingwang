package com.logistics.platform.common;

import lombok.Data;

import java.io.Serializable;

/**
 * 统一响应结构。
 */
@Data
public class Result<T> implements Serializable {
    public static final int OK = 200;
    public static final int FAIL = 500;
    public static final int FORBIDDEN = 403;
    public static final int UNAUTHORIZED = 401;

    private int code;
    private String message;
    private T data;

    public static <T> Result<T> success(T data) {
        Result<T> r = new Result<>();
        r.code = OK;
        r.message = "ok";
        r.data = data;
        return r;
    }

    public static <T> Result<T> success() {
        return success(null);
    }

    public static <T> Result<T> fail(String message) {
        return fail(FAIL, message);
    }

    public static <T> Result<T> fail(int code, String message) {
        Result<T> r = new Result<>();
        r.code = code;
        r.message = message;
        return r;
    }

    /** 使用统一错误码构造失败响应。 */
    public static <T> Result<T> fail(ErrorCode errorCode) {
        return fail(errorCode.getCode(), errorCode.getMessage());
    }

    /** 使用统一错误码构造失败响应，并附加细节说明。 */
    public static <T> Result<T> fail(ErrorCode errorCode, String detail) {
        String msg = (detail == null || detail.isBlank())
                ? errorCode.getMessage()
                : errorCode.getMessage() + "：" + detail;
        return fail(errorCode.getCode(), msg);
    }
}
