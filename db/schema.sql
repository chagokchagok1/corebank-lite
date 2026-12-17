-- 코어뱅킹 라이트 스키마 (PostgreSQL 16) v0.2, 2026-11-27
-- 설계 결정 D1~D7의 사유는 docs/erd.md 5절에 기록한다.
--
-- 금액은 원 단위 BIGINT. 소수점 타입은 사용하지 않는다.
-- 주의: 실험 ①(동시성)에서 "락 없음" 상태의 문제를 재현하기 위해
--       account.balance 에 CHECK (balance >= 0) 제약을 일부러 두지 않았다.
--       (실험에서 방어선으로 추가했을 때의 차이도 비교 항목으로 기록)
-- 주의: ledger_entry 조회용 인덱스는 실험 ④ 전까지 일부러 만들지 않는다.

-- D5: 시각은 TIMESTAMPTZ, 표시·거래일자 기준은 한국 시간
ALTER DATABASE corebank SET timezone TO 'Asia/Seoul';
SET timezone TO 'Asia/Seoul';

CREATE TABLE customer (
    id          BIGSERIAL    PRIMARY KEY,
    name        VARCHAR(50)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- D7: 계좌번호 형식 110-NNN-NNNNNN. 일련번호는 account_no_seq 에서 받는다.
--     n = nextval('account_no_seq') 일 때
--     '110-' || lpad((n / 1000000)::text, 3, '0') || '-' || lpad((n % 1000000)::text, 6, '0')
--     시스템 계좌는 999-000-000001 (시퀀스 미사용)
CREATE SEQUENCE account_no_seq START 1;

CREATE TABLE account (
    id            BIGSERIAL   PRIMARY KEY,
    customer_id   BIGINT      REFERENCES customer(id),    -- 시스템 계좌는 NULL
    account_no    VARCHAR(20) NOT NULL UNIQUE,
    is_system     BOOLEAN     NOT NULL DEFAULT FALSE,     -- 입출금 상대편(현금 계좌)
    balance       BIGINT      NOT NULL DEFAULT 0,         -- CHECK (balance >= 0) 의도적 미적용
    version       BIGINT      NOT NULL DEFAULT 0,         -- 낙관적 락용
    status        VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_account_status  CHECK (status IN ('ACTIVE', 'CLOSED')),
    CONSTRAINT ck_account_no_fmt  CHECK (account_no ~ '^[0-9]{3}-[0-9]{3}-[0-9]{6}$'),
    CONSTRAINT ck_account_owner   CHECK ((is_system AND customer_id IS NULL)
                                      OR (NOT is_system AND customer_id IS NOT NULL))
);

-- D1: 시스템 계좌는 1개만 둔다(입출금 시 이 행이 경합 지점이 됨을 알고 유지).
CREATE UNIQUE INDEX ux_account_single_system ON account (is_system) WHERE is_system;

-- 이체 요청. idempotency_key UNIQUE 가 중복 요청 방지의 기본 장치 (실험 ②)
-- D3: 이체 1건은 한 트랜잭션에서 처리한다. 커밋된 행은 COMPLETED 또는 FAILED 뿐이다.
--     IN_PROGRESS 는 "선기록 후 처리" 방식 비교용으로 남겨 둔 값이며,
--     현재 방식에서는 커밋된 IN_PROGRESS 가 있으면 불변식 I6 위반이다.
--     업무 실패(잔액 부족, 해지 계좌)는 FAILED 로 기록하고 같은 키 재요청에는 같은 결과를 돌려준다.
CREATE TABLE transfer (
    id               BIGSERIAL    PRIMARY KEY,
    idempotency_key  VARCHAR(64)  NOT NULL UNIQUE,
    request_hash     VARCHAR(64)  NOT NULL,               -- 같은 키 + 다른 본문 감지용
    from_account_id  BIGINT       NOT NULL REFERENCES account(id),
    to_account_id    BIGINT       NOT NULL REFERENCES account(id),
    amount           BIGINT       NOT NULL,
    status           VARCHAR(12)  NOT NULL,
    fail_reason      VARCHAR(100),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at     TIMESTAMPTZ,
    CONSTRAINT ck_transfer_amount    CHECK (amount > 0),
    CONSTRAINT ck_transfer_accounts  CHECK (from_account_id <> to_account_id),
    CONSTRAINT ck_transfer_status    CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_transfer_fail      CHECK ((status = 'FAILED') = (fail_reason IS NOT NULL))
);

-- 복식부기 원장. 한 거래(tx_id)는 DEBIT 합 = CREDIT 합 이어야 한다.
-- 계좌 기준: CREDIT = 잔액 증가, DEBIT = 잔액 감소 (시스템 계좌도 같은 규칙)
--   입금   : 고객 CREDIT / 시스템 DEBIT
--   출금   : 고객 DEBIT  / 시스템 CREDIT
--   이체   : 출금 계좌 DEBIT / 입금 계좌 CREDIT
-- D2: 거래 헤더 테이블은 두지 않는다. 같은 거래의 분개는 tx_id(UUID 문자열)로 묶는다.
-- D4: balance_after = 이 분개 반영 직후 해당 계좌 잔액(거래내역의 "잔액" 컬럼).
-- D5: tx_date = 거래일자(한국 시간). 정산 배치(실험 ③)는 이 컬럼으로 하루치를 자른다.
CREATE TABLE ledger_entry (
    id             BIGSERIAL    PRIMARY KEY,
    tx_id          VARCHAR(36)  NOT NULL,
    account_id     BIGINT       NOT NULL REFERENCES account(id),
    entry_type     VARCHAR(6)   NOT NULL,
    amount         BIGINT       NOT NULL,
    balance_after  BIGINT       NOT NULL,
    tx_type        VARCHAR(10)  NOT NULL,
    transfer_id    BIGINT       REFERENCES transfer(id),
    tx_date        DATE         NOT NULL DEFAULT (now() AT TIME ZONE 'Asia/Seoul')::date,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_ledger_entry_type   CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ck_ledger_amount       CHECK (amount > 0),
    CONSTRAINT ck_ledger_tx_type      CHECK (tx_type IN ('DEPOSIT', 'WITHDRAW', 'TRANSFER')),
    CONSTRAINT ck_ledger_transfer_ref CHECK ((tx_type = 'TRANSFER') = (transfer_id IS NOT NULL))
);

-- 일 대사 결과 (실험 ③)
CREATE TABLE settlement (
    id              BIGSERIAL    PRIMARY KEY,
    settle_date     DATE         NOT NULL UNIQUE,
    total_tx_count  BIGINT       NOT NULL,
    debit_sum       BIGINT       NOT NULL,
    credit_sum      BIGINT       NOT NULL,
    mismatch_count  BIGINT       NOT NULL,
    status          VARCHAR(12)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_settlement_status CHECK (status IN ('COMPLETED', 'FAILED'))
);

-- D6: 불변식 검증용 초기 잔액 스냅샷. 업무 테이블이 아니며 scripts/seed.sql 이 채운다.
CREATE TABLE account_initial (
    account_id       BIGINT  PRIMARY KEY REFERENCES account(id),
    initial_balance  BIGINT  NOT NULL
);

-- 대사 불일치 결과 (실험 ③). 배치가 찾은 불일치 1건 = 1행.
--   source LEDGER   : 원장 내부 대사(거래별 차변 합 = 대변 합, 분개 2건). tx_ref = ledger_entry.tx_id
--   source EXTERNAL : 대외 파일 대사(가상 대외기관 결과 파일 vs transfer). tx_ref = 거래고유번호(idempotency_key)
-- UNIQUE 를 일부러 두지 않는다: "재시작 시 결과 중복 없음"을 DB 제약이 아니라 배치 재시작(체크포인트)으로
-- 지키는지 측정하기 위해서다. 중복 여부는 (settle_date, source, mismatch_type, tx_ref) 로 센다.
CREATE TABLE recon_mismatch (
    id               BIGSERIAL    PRIMARY KEY,
    settle_date      DATE         NOT NULL,
    source           VARCHAR(10)  NOT NULL,
    mismatch_type    VARCHAR(30)  NOT NULL,
    tx_ref           VARCHAR(64)  NOT NULL,
    internal_amount  BIGINT,
    external_amount  BIGINT,
    detail           VARCHAR(200),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_recon_source CHECK (source IN ('LEDGER', 'EXTERNAL')),
    CONSTRAINT ck_recon_type   CHECK (mismatch_type IN (
        'UNBALANCED', 'MISSING_ENTRY',                                     -- LEDGER
        'MISSING_IN_EXTERNAL', 'MISSING_IN_INTERNAL', 'AMOUNT_MISMATCH', 'DUPLICATE_IN_EXTERNAL'))  -- EXTERNAL
);
CREATE INDEX ix_recon_mismatch_date ON recon_mismatch (settle_date, source);

-- 대외 파일 적재(실험 ③). 파일 한 줄 = 1행. line_no 로 재적재 중복을 확인한다.
CREATE TABLE recon_external_staging (
    id            BIGSERIAL    PRIMARY KEY,
    settle_date   DATE         NOT NULL,
    line_no       BIGINT       NOT NULL,
    tx_ref        VARCHAR(64)  NOT NULL,
    amount        BIGINT       NOT NULL,
    result_code   VARCHAR(10)  NOT NULL,
    processed_at  TIMESTAMPTZ
);
CREATE INDEX ix_recon_external_ref ON recon_external_staging (settle_date, tx_ref);
