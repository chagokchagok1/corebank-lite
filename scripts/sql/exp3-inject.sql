-- 실험 ③ 불일치 150건 주입 + 정답지(exp3_expected) 기록. exp3-generate.sql 다음에 실행한다.
-- 변수: d = 거래일
--   원장(LEDGER)    UNBALANCED 30 (대변 금액 +1), MISSING_ENTRY 20 (대변 분개 삭제)
--   대외(EXTERNAL)  MISSING_IN_EXTERNAL 25, AMOUNT_MISMATCH 25, DUPLICATE_IN_EXTERNAL 25 (파일 생성 시 반영),
--                   MISSING_IN_INTERNAL 25 (파일에만 있는 가짜 거래)
-- 원장 주입은 일부러 불변식(I3·I4·I5·I7)을 깬다. 실험 후 scripts/reset.sh 로 되돌린다.
\set ON_ERROR_STOP 1
BEGIN;

-- 실험 전용 정답지(업무 테이블 아님)
CREATE TABLE IF NOT EXISTS exp3_expected (
    source         VARCHAR(10) NOT NULL,
    mismatch_type  VARCHAR(30) NOT NULL,
    tx_ref         VARCHAR(64) NOT NULL,
    transfer_id    BIGINT
);
TRUNCATE exp3_expected;

SELECT setseed(0.7) AS seed \gset

-- 서로 겹치지 않는 이체 125건을 골라 유형을 나눈다
CREATE TEMP TABLE picked ON COMMIT DROP AS
SELECT p.id, p.idempotency_key, row_number() OVER (ORDER BY p.r) AS rn
FROM (SELECT id, idempotency_key, random() AS r
      FROM transfer
      WHERE idempotency_key LIKE 'TX' || to_char(:'d'::date, 'YYYYMMDD') || '%'
      ORDER BY r
      LIMIT 125) p;

CREATE TEMP TABLE picked_tx ON COMMIT DROP AS
SELECT DISTINCT ON (l.transfer_id) l.transfer_id, l.tx_id
FROM ledger_entry l
WHERE l.transfer_id IN (SELECT id FROM picked);

INSERT INTO exp3_expected (source, mismatch_type, tx_ref, transfer_id)
SELECT CASE WHEN p.rn <= 50 THEN 'LEDGER' ELSE 'EXTERNAL' END,
       CASE WHEN p.rn <= 30  THEN 'UNBALANCED'
            WHEN p.rn <= 50  THEN 'MISSING_ENTRY'
            WHEN p.rn <= 75  THEN 'MISSING_IN_EXTERNAL'
            WHEN p.rn <= 100 THEN 'AMOUNT_MISMATCH'
            ELSE                  'DUPLICATE_IN_EXTERNAL' END,
       CASE WHEN p.rn <= 50 THEN x.tx_id ELSE p.idempotency_key END,
       p.id
FROM picked p JOIN picked_tx x ON x.transfer_id = p.id;

INSERT INTO exp3_expected (source, mismatch_type, tx_ref, transfer_id)
SELECT 'EXTERNAL', 'MISSING_IN_INTERNAL', 'FAKE' || to_char(:'d'::date, 'YYYYMMDD') || lpad(g::text, 6, '0'), NULL
FROM generate_series(1, 25) g;

-- 원장 훼손
UPDATE ledger_entry SET amount = amount + 1
WHERE entry_type = 'CREDIT'
  AND tx_id IN (SELECT tx_ref FROM exp3_expected WHERE mismatch_type = 'UNBALANCED');

DELETE FROM ledger_entry
WHERE entry_type = 'CREDIT'
  AND tx_id IN (SELECT tx_ref FROM exp3_expected WHERE mismatch_type = 'MISSING_ENTRY');

COMMIT;

SELECT mismatch_type, COUNT(*) FROM exp3_expected GROUP BY mismatch_type ORDER BY 1;
