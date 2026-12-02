package com.corebank.core.common.error;

/**
 * 업무 규칙 위반을 나타내는 예외. GlobalExceptionHandler가 ErrorCode의 HTTP 상태로 변환한다.
 *
 * 주의: RuntimeException이므로 @Transactional 메서드 안에서 던지면 롤백된다.
 * 이체 FAILED처럼 실패 자체를 커밋해야 하는 경우는 던지는 위치를 따로 설계한다(roadmap 4단계 함정 ②).
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.defaultMessage());
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
