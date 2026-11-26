package com.logistics.platform.common;

import lombok.Getter;

/**
 * 业务异常：抛出后由 GlobalExceptionHandler 转为统一响应。
 */
@Getter
public class BizException extends RuntimeException {
    private final int code;

    public BizException(String message) {
        super(message);
        this.code = Result.FAIL;
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    /** 基于统一错误码构造（推荐）。 */
    public BizException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.code = errorCode.getCode();
    }

    /** 基于统一错误码构造，并附加细节说明。 */
    public BizException(ErrorCode errorCode, String detail) {
        super(detail == null || detail.isBlank()
                ? errorCode.getMessage()
                : errorCode.getMessage() + "：" + detail);
        this.code = errorCode.getCode();
    }
}
