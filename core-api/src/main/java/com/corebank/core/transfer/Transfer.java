package com.corebank.core.transfer;

import java.time.OffsetDateTime;

/**
 * transfer 테이블 행. 같은 트랜잭션 안에서 IN_PROGRESS 로 INSERT(키 선점) → COMPLETED/FAILED 로 바뀐다.
 * 커밋되는 상태는 COMPLETED/FAILED 뿐이다(설계 D3, 불변식 I6).
 */
public class Transfer {

    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";

    private Long id;
    private String idempotencyKey;
    private String requestHash;
    private long fromAccountId;
    private long toAccountId;
    private long amount;
    private String status;
    private String failReason;
    private OffsetDateTime createdAt;
    private OffsetDateTime completedAt;

    private Transfer() {
    }

    public static Transfer start(String idempotencyKey, String requestHash,
                                 long fromAccountId, long toAccountId, long amount) {
        Transfer transfer = new Transfer();
        transfer.idempotencyKey = idempotencyKey;
        transfer.requestHash = requestHash;
        transfer.fromAccountId = fromAccountId;
        transfer.toAccountId = toAccountId;
        transfer.amount = amount;
        transfer.status = IN_PROGRESS;
        return transfer;
    }

    public void complete() {
        this.status = COMPLETED;
    }

    /** failReason 에는 ErrorCode 이름을 넣는다(재전송 시 같은 오류 코드로 응답하기 위해). */
    public void fail(String failReason) {
        this.status = FAILED;
        this.failReason = failReason;
    }

    public boolean isFailed() {
        return FAILED.equals(status);
    }

    public Long getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public long getFromAccountId() {
        return fromAccountId;
    }

    public long getToAccountId() {
        return toAccountId;
    }

    public long getAmount() {
        return amount;
    }

    public String getStatus() {
        return status;
    }

    public String getFailReason() {
        return failReason;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }
}
