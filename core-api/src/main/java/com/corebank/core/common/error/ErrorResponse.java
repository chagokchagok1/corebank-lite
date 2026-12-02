package com.corebank.core.common.error;

/**
 * 공통 오류 응답 형식: { "code": "INSUFFICIENT_BALANCE", "message": "..." }
 */
public record ErrorResponse(String code, String message) {

    public static ErrorResponse of(ErrorCode errorCode, String message) {
        return new ErrorResponse(errorCode.name(), message);
    }
}
