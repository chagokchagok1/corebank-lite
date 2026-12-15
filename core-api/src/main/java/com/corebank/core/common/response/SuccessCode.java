package com.corebank.core.common.response;

import org.springframework.http.HttpStatus;

/**
 * 성공 코드 목록. ErrorCode 와 같은 규칙: HTTP 상태 + 기본 메시지.
 * 기준: docs/functional-spec.md 0절 "성공 코드". 코드를 추가하면 명세서 표도 함께 갱신한다.
 */
public enum SuccessCode {

    // 200
    OK(HttpStatus.OK, "정상 처리되었습니다."),
    DEPOSIT_COMPLETED(HttpStatus.OK, "입금되었습니다."),
    WITHDRAW_COMPLETED(HttpStatus.OK, "출금되었습니다."),
    TRANSFER_REPLAYED(HttpStatus.OK, "이미 처리된 이체입니다. 기존 결과를 반환합니다."),

    // 201
    CUSTOMER_CREATED(HttpStatus.CREATED, "고객이 등록되었습니다."),
    ACCOUNT_OPENED(HttpStatus.CREATED, "계좌가 개설되었습니다."),
    TRANSFER_COMPLETED(HttpStatus.CREATED, "이체가 완료되었습니다.");

    private final HttpStatus status;
    private final String message;

    SuccessCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}
