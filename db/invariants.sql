-- 정합성 검증 규칙 (모든 실험 직후 실행, 위반 건수가 0이어야 한다)
-- 전제: 초기 데이터 적재 직후의 계좌별 잔액을 account_initial 에 스냅샷으로 저장해 둔다.
--   CREATE TABLE account_initial AS SELECT id AS account_id, balance AS initial_balance FROM account;

-- I1. 전체 잔액 합계 불변 (이체만 수행한 경우: 시스템 계좌 포함 합계가 초기와 같아야 함)
SELECT (SELECT SUM(balance) FROM account)
     - (SELECT SUM(initial_balance) FROM account_initial) AS i1_diff;      -- 기대값 0

-- I2. 음수 잔액 계좌 수 (시스템 계좌 제외)
SELECT COUNT(*) AS i2_negative_accounts
FROM account
WHERE is_system = FALSE AND balance < 0;                                  -- 기대값 0

-- I3. 차변 합 != 대변 합 인 거래 수
SELECT COUNT(*) AS i3_unbalanced_tx
FROM (
    SELECT tx_id
    FROM ledger_entry
    GROUP BY tx_id
    HAVING SUM(CASE WHEN entry_type = 'DEBIT'  THEN amount ELSE 0 END)
        <> SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE 0 END)
) t;                                                                      -- 기대값 0

-- I4. 잔액 != 초기 잔액 + 원장 합계 인 계좌 수
SELECT COUNT(*) AS i4_mismatch_accounts
FROM account a
JOIN account_initial i ON i.account_id = a.id
LEFT JOIN (
    SELECT account_id,
           SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE -amount END) AS net
    FROM ledger_entry
    GROUP BY account_id
) l ON l.account_id = a.id
WHERE a.balance <> i.initial_balance + COALESCE(l.net, 0);               -- 기대값 0
