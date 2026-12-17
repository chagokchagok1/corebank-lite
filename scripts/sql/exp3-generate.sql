-- 실험 ③ 대량 거래 생성(가상 데이터). scripts/exp3-data.sh 에서 reset 직후 실행한다.
-- 변수: n = 이체 건수, d = 거래일(YYYY-MM-DD)
-- 고객 계좌(id 2..2001) 사이 무작위 이체 n건 + 원장 2n건. 잔액·balance_after 까지 맞춰서 불변식 I1~I7 = 0 상태로 만든다.
\set ON_ERROR_STOP 1
BEGIN;

SELECT setseed(0.3) AS seed \gset

-- 이체 i: 출금 f, 입금 t(f 와 다름), 금액 10~1,000원, 거래일 하루에 고르게 분포
CREATE TEMP TABLE gen ON COMMIT DROP AS
SELECT i, f,
       2 + ((f - 2 + 1 + floor(random() * 1999)::int) % 2000)                        AS t,
       (1 + floor(random() * 100)::int) * 10                                           AS amount,
       'TX' || to_char(:'d'::date, 'YYYYMMDD') || lpad(i::text, 8, '0')              AS tx_ref,
       md5('tx' || :'d' || i)::uuid::text                                              AS tx_id,
       (:'d'::date)::timestamp AT TIME ZONE 'Asia/Seoul'
           + (i * 86399.0 / :n) * interval '1 second'                                 AS ts
FROM (SELECT i, 2 + floor(random() * 2000)::int AS f FROM generate_series(1, :n) AS i) s;

INSERT INTO transfer (idempotency_key, request_hash, from_account_id, to_account_id, amount, status, created_at, completed_at)
SELECT tx_ref, md5(f || ':' || t || ':' || amount), f, t, amount, 'COMPLETED', ts, ts
FROM gen
ORDER BY i;

-- 분개: 출금 DEBIT → 입금 CREDIT 순. balance_after 는 계좌별 누적합(초기 잔액 기준)
INSERT INTO ledger_entry (tx_id, account_id, entry_type, amount, balance_after, tx_type, transfer_id, tx_date, created_at)
SELECT e.tx_id, e.account_id, e.entry_type, e.amount,
       ai.initial_balance + SUM(e.delta) OVER (PARTITION BY e.account_id ORDER BY e.i, e.side),
       'TRANSFER', e.transfer_id, :'d'::date, e.ts
FROM (
    SELECT g.i, 0 AS side, g.tx_id, g.f AS account_id, 'DEBIT' AS entry_type, g.amount, -g.amount AS delta, tr.id AS transfer_id, g.ts
    FROM gen g JOIN transfer tr ON tr.idempotency_key = g.tx_ref
    UNION ALL
    SELECT g.i, 1, g.tx_id, g.t, 'CREDIT', g.amount, g.amount, tr.id, g.ts
    FROM gen g JOIN transfer tr ON tr.idempotency_key = g.tx_ref
) e
JOIN account_initial ai ON ai.account_id = e.account_id
ORDER BY e.i, e.side;

UPDATE account a
SET balance = a.balance + n.net,
    version = a.version + 1
FROM (SELECT account_id, SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE -amount END) AS net
      FROM ledger_entry GROUP BY account_id) n
WHERE a.id = n.account_id;

COMMIT;
ANALYZE transfer;
ANALYZE ledger_entry;
