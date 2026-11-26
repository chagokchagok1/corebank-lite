-- 코어뱅킹 라이트 스키마 (PostgreSQL)
-- 금액은 원 단위 BIGINT. 소수점 타입은 사용하지 않는다.
-- 주의: 실험 ①(동시성)에서 "락 없음" 상태의 문제를 재현하기 위해
--       account.balance 에 CHECK (balance >= 0) 제약을 일부러 두지 않았다.
--       (실험에서 방어선으로 추가했을 때의 차이도 비교 항목으로 기록)
-- 주의: ledger_entry 조회용 인덱스는 실험 ④ 전까지 일부러 만들지 않는다.

CREATE TABLE customer (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(50)  NOT NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE TABLE account (
    id            BIGSERIAL PRIMARY KEY,
    customer_id   BIGINT      REFERENCES customer(id),   -- 시스템 계좌는 NULL
    account_no    VARCHAR(20) NOT NULL UNIQUE,
    is_system     BOOLEAN     NOT NULL DEFAULT FALSE,    -- 입출금 상대편(현금 계좌)
    balance       BIGINT      NOT NULL DEFAULT 0,
    version       BIGINT      NOT NULL DEFAULT 0,        -- 낙관적 락용
    status        VARCHAR(10) NOT NULL DEFAULT 'ACTIVE', -- ACTIVE / CLOSED
    created_at    TIMESTAMP   NOT NULL DEFAULT now()
);

-- 이체 요청. idempotency_key UNIQUE 가 중복 요청 방지의 기본 장치 (실험 ②)
CREATE TABLE transfer (
    id               BIGSERIAL PRIMARY KEY,
    idempotency_key  VARCHAR(64) NOT NULL UNIQUE,
    request_hash     VARCHAR(64) NOT NULL,               -- 같은 키 + 다른 본문 감지용
    from_account_id  BIGINT      NOT NULL REFERENCES account(id),
    to_account_id    BIGINT      NOT NULL REFERENCES account(id),
    amount           BIGINT      NOT NULL CHECK (amount > 0),
    status           VARCHAR(12) NOT NULL,               -- IN_PROGRESS / COMPLETED / FAILED
    fail_reason      VARCHAR(100),
    created_at       TIMESTAMP   NOT NULL DEFAULT now(),
    completed_at     TIMESTAMP,
    CHECK (from_account_id <> to_account_id)
);

-- 복식부기 원장. 한 거래(tx_id)는 DEBIT 합 = CREDIT 합 이어야 한다.
-- 고객 계좌 기준: CREDIT = 잔액 증가, DEBIT = 잔액 감소
--   입금   : 고객 CREDIT / 시스템 DEBIT
--   출금   : 고객 DEBIT  / 시스템 CREDIT
--   이체   : 출금 계좌 DEBIT / 입금 계좌 CREDIT
CREATE TABLE ledger_entry (
    id          BIGSERIAL PRIMARY KEY,
    tx_id       VARCHAR(36) NOT NULL,                    -- 같은 거래의 분개를 묶는 ID
    account_id  BIGINT      NOT NULL REFERENCES account(id),
    entry_type  VARCHAR(6)  NOT NULL CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    amount      BIGINT      NOT NULL CHECK (amount > 0),
    tx_type     VARCHAR(10) NOT NULL,                    -- DEPOSIT / WITHDRAW / TRANSFER
    transfer_id BIGINT      REFERENCES transfer(id),
    created_at  TIMESTAMP   NOT NULL DEFAULT now()
);

-- 일 대사 결과 (실험 ③)
CREATE TABLE settlement (
    id              BIGSERIAL PRIMARY KEY,
    settle_date     DATE        NOT NULL UNIQUE,
    total_tx_count  BIGINT      NOT NULL,
    debit_sum       BIGINT      NOT NULL,
    credit_sum      BIGINT      NOT NULL,
    mismatch_count  BIGINT      NOT NULL,
    status          VARCHAR(12) NOT NULL,                -- COMPLETED / FAILED
    created_at      TIMESTAMP   NOT NULL DEFAULT now()
);
