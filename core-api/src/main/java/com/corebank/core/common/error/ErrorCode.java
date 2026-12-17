package com.corebank.core.common.error;

import org.springframework.http.HttpStatus;

/**
 * 오류 코드 목록. 기준: docs/functional-spec.md 0절 "공통 오류 코드".
 * 코드를 추가하면 명세서 표도 함께 갱신한다.
 */
public enum ErrorCode {

    // 400
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),

    // 404
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 경로가 없습니다."),
    CUSTOMER_NOT_FOUND(HttpStatus.NOT_FOUND, "고객을 찾을 수 없습니다."),
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "계좌를 찾을 수 없습니다."),
    TRANSFER_NOT_FOUND(HttpStatus.NOT_FOUND, "이체 내역을 찾을 수 없습니다."),

    // 405
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),

    // 409
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "같은 멱등키로 다른 요청이 이미 처리되었습니다."),
    OPTIMISTIC_LOCK_FAILED(HttpStatus.CONFLICT, "동시 요청이 많아 처리하지 못했습니다. 다시 시도해 주세요."),
    LOCK_CONFLICT(HttpStatus.CONFLICT, "잠금 충돌(데드락 등)로 처리하지 못했습니다. 다시 시도해 주세요."),

    // 422
    INSUFFICIENT_BALANCE(HttpStatus.UNPROCESSABLE_CONTENT, "잔액이 부족합니다."),
    SAME_ACCOUNT(HttpStatus.UNPROCESSABLE_CONTENT, "출금 계좌와 입금 계좌가 같습니다."),
    ACCOUNT_CLOSED(HttpStatus.UNPROCESSABLE_CONTENT, "해지된 계좌입니다."),

    // 500
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus status() {
        return status;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
