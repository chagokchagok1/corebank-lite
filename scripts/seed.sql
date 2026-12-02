-- 초기 데이터 적재 (가상 데이터)
-- 시스템 계좌 1 / 고객 1,000 / 고객 계좌 2,000(고객당 2개) / 고객 계좌당 1,000,000원
-- 빈 테이블에서만 실행한다. 보통은 scripts/reset.sh 로 실행.
--
-- 초기 잔액은 원장 없이 직접 넣고, 그 상태를 account_initial 스냅샷으로 남긴다.
-- 불변식 I1·I4는 이 스냅샷을 기준으로 이후 거래를 검증한다.

BEGIN;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM customer) OR EXISTS (SELECT 1 FROM account) THEN
        RAISE EXCEPTION 'seed.sql: 데이터가 이미 있습니다. scripts/reset.sh 로 실행하세요.';
    END IF;
END $$;

-- 1) 시스템 계좌: 스냅샷보다 먼저 만든다(I1·I4 기준에 포함되어야 함). 잔액 0에서 시작.
INSERT INTO account (customer_id, account_no, is_system, balance)
VALUES (NULL, '999-000-000001', TRUE, 0);

-- 2) 고객 1,000명
INSERT INTO customer (name)
SELECT '고객' || lpad(g::text, 4, '0')
FROM generate_series(1, 1000) AS g;

-- 3) 고객 계좌 2,000개: 고객 n 의 계좌는 account.id = 2n, 2n + 1
--    계좌번호는 account_no_seq 일련번호로 110-NNN-NNNNNN 형식
INSERT INTO account (customer_id, account_no, balance)
SELECT s.customer_id,
       '110-' || lpad((s.n / 1000000)::text, 3, '0')
              || '-' || lpad((s.n % 1000000)::text, 6, '0'),
       1000000
FROM (
    SELECT o.customer_id, nextval('account_no_seq') AS n
    FROM (
        SELECT c.id AS customer_id, k
        FROM customer c
        CROSS JOIN generate_series(1, 2) AS k
        ORDER BY c.id, k
    ) o
) s
ORDER BY s.n;

-- 4) 초기 잔액 스냅샷
INSERT INTO account_initial (account_id, initial_balance)
SELECT id, balance FROM account;

COMMIT;

-- 적재 결과 요약
SELECT (SELECT COUNT(*) FROM customer)                                  AS customers,
       (SELECT COUNT(*) FROM account WHERE NOT is_system)               AS customer_accounts,
       (SELECT COUNT(*) FROM account WHERE is_system)                   AS system_accounts,
       (SELECT SUM(balance) FROM account WHERE NOT is_system)           AS customer_balance_sum,
       (SELECT MIN(account_no) FROM account WHERE NOT is_system)        AS first_account_no,
       (SELECT MAX(account_no) FROM account WHERE NOT is_system)        AS last_account_no;
