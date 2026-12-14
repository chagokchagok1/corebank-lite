package com.corebank.core.common.response;

import org.springframework.http.ResponseEntity;

import com.corebank.core.common.error.ErrorCode;

/**
 * 공통 응답 형식: { "success": true, "code": "CUSTOMER_CREATED", "message": "...", "data": {...} }
 *
 * 성공은 SuccessCode, 실패는 ErrorCode 가 HTTP 상태와 메시지를 정한다.
 * 두 메서드 모두 ResponseEntity 를 돌려주므로 상태코드와 본문이 항상 같은 enum 에서 나온다.
 * 실패 시 data 는 null 이다.
 */
public record ApiResponse<T>(boolean success, String code, String message, T data) {

    /** 성공 응답. 컨트롤러에서 사용한다. */
    public static <T> ResponseEntity<ApiResponse<T>> of(SuccessCode code, T data) {
        return ResponseEntity.status(code.status())
                .body(new ApiResponse<>(true, code.name(), code.message(), data));
    }

    /** 실패 응답. GlobalExceptionHandler 에서 사용한다. */
    public static ResponseEntity<ApiResponse<Void>> fail(ErrorCode code, String message) {
        return ResponseEntity.status(code.status())
                .body(new ApiResponse<>(false, code.name(), message, null));
    }
}
