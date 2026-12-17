package com.corebank.core.transfer;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TransferMapper {

    /**
     * 멱등키 선점. 키가 이미 있으면 아무것도 하지 않고 0을 반환한다(ON CONFLICT DO NOTHING).
     * 같은 키가 동시에 오면 PG 가 UNIQUE 인덱스에서 뒤 요청을 앞 요청 커밋까지 대기시킨다.
     * 예외 대신 0을 받으므로 트랜잭션이 깨지지 않고 이어서 기존 행을 조회할 수 있다.
     */
    int insertIfAbsent(Transfer transfer);

    /** 실험 ② 비교용 일반 INSERT. 키가 이미 있으면 UNIQUE 위반(DuplicateKeyException)이 난다. */
    int insert(Transfer transfer);

    Transfer findByIdempotencyKey(String idempotencyKey);

    /** status, fail_reason 반영. COMPLETED 면 completed_at 도 기록한다. */
    int updateResult(Transfer transfer);
}
