package com.corebank.core.transfer;

/**
 * 실험 ② 멱등키 처리 방식. 설정 corebank.transfer.idempotency-mode 로 고른다.
 */
public enum IdempotencyMode {

    /**
     * 멱등키 무시(기준 버전). 저장 키를 매번 새 UUID 로 바꿔서 재전송이 모두 새 이체가 된다.
     * 상태 조회(GET /transfers/{key})로도 원거래를 찾을 수 없다.
     */
    NONE,

    /**
     * 앱에서 먼저 조회하고 없으면 INSERT. 순차 재전송은 막지만 동시 재전송은 둘 다 "없음"을 본다.
     * 이 프로젝트는 UNIQUE 제약이 있어서 뒤 요청이 중복 키 오류(500)로 끝난다. 제약이 없으면 이중 이체가 된다.
     */
    CHECK_THEN_INSERT,

    /**
     * DB UNIQUE + INSERT ... ON CONFLICT DO NOTHING 으로 키를 선점한다(현재 방식).
     * 동시 요청은 PG 가 앞 요청 커밋까지 대기시키고, 뒤 요청은 0건을 받아 기존 결과를 돌려준다.
     */
    DB_UNIQUE
}
