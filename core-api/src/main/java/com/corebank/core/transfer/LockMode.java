package com.corebank.core.transfer;

/**
 * 실험 ① 이체 동시성 제어 방식. 설정 corebank.transfer.lock-mode 로 고른다.
 */
public enum LockMode {

    /** 락 없음. 조회 → 메모리 계산 → 덮어쓰기. 동시 요청에서 갱신 손실(lost update)이 난다. 기준 버전. */
    NONE,

    /** 낙관적 락. UPDATE ... WHERE version = ? 가 0건이면 충돌로 보고 롤백(설정에 따라 재시도). */
    OPTIMISTIC,

    /** 비관적 락. SELECT ... FOR NO KEY UPDATE 를 계좌 ID 오름차순으로 잡는다(데드락 방지). */
    PESSIMISTIC,

    /** 비관적 락이지만 출금 → 입금 계좌 순으로 잡는다. A→B, B→A 가 동시에 오면 데드락이 난다(재현용). */
    PESSIMISTIC_UNORDERED;

    boolean isPessimistic() {
        return this == PESSIMISTIC || this == PESSIMISTIC_UNORDERED;
    }
}
