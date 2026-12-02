-- 정합성 검증 규칙 v0.2 (모든 실험 직후 실행, 모든 값이 0이어야 한다)
-- 전제: scripts/seed.sql 이 초기 데이터 적재 직후 account_initial 스냅샷을 만든다.
-- 실행: scripts/check.sh  (또는 psql -f db/invariants.sql)
--
-- I1 전체 잔액 합계(시스템 계좌 포함) - 초기 합계
--    입금·출금은 시스템 계좌와, 이체는 고객 계좌끼리 상쇄되므로 어떤 거래 후에도 0이어야 한다.
-- I2 잔액이 음수인 고객 계좌 수 (시스템 계좌는 입금이 쌓이면 음수가 정상이므로 제외)
-- I3 차변 합 <> 대변 합 인 거래(tx_id) 수
-- I4 잔액 <> 초기 잔액 + 원장 순합계 인 계좌 수 (스냅샷 이후 개설 계좌는 초기 잔액 0으로 본다)
-- I5 이체-원장 불일치 수
--    COMPLETED 인데 분개가 "출금 계좌 DEBIT 1건 + 입금 계좌 CREDIT 1건, 금액 일치"가 아니거나
--    COMPLETED 가 아닌데 분개가 있는 이체
-- I6 커밋된 IN_PROGRESS 이체 수 (D3: 이체는 한 트랜잭션 처리이므로 보이면 안 된다)
-- I7 마지막 분개의 balance_after <> 현재 잔액 인 계좌 수 (D4)

SELECT
    -- I1
    (SELECT COALESCE(SUM(balance), 0) FROM account)
  - (SELECT COALESCE(SUM(initial_balance), 0) FROM account_initial)          AS i1_total_diff,

    -- I2
    (SELECT COUNT(*) FROM account
      WHERE NOT is_system AND balance < 0)                                    AS i2_negative_accounts,

    -- I3
    (SELECT COUNT(*) FROM (
        SELECT tx_id
        FROM ledger_entry
        GROUP BY tx_id
        HAVING SUM(CASE WHEN entry_type = 'DEBIT'  THEN amount ELSE 0 END)
            <> SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE 0 END)
    ) t)                                                                      AS i3_unbalanced_tx,

    -- I4
    (SELECT COUNT(*)
       FROM account a
       LEFT JOIN account_initial i ON i.account_id = a.id
       LEFT JOIN (
           SELECT account_id,
                  SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE -amount END) AS net
           FROM ledger_entry
           GROUP BY account_id
       ) l ON l.account_id = a.id
      WHERE a.balance <> COALESCE(i.initial_balance, 0) + COALESCE(l.net, 0)) AS i4_mismatch_accounts,

    -- I5
    (SELECT COUNT(*) FROM (
        SELECT t.id, t.status,
               COUNT(l.id)                                                     AS n,
               COUNT(*) FILTER (WHERE l.entry_type = 'DEBIT'
                                  AND l.account_id = t.from_account_id
                                  AND l.amount = t.amount)                     AS d,
               COUNT(*) FILTER (WHERE l.entry_type = 'CREDIT'
                                  AND l.account_id = t.to_account_id
                                  AND l.amount = t.amount)                     AS c
        FROM transfer t
        LEFT JOIN ledger_entry l ON l.transfer_id = t.id
        GROUP BY t.id, t.status
    ) x
     WHERE (status = 'COMPLETED' AND NOT (n = 2 AND d = 1 AND c = 1))
        OR (status <> 'COMPLETED' AND n > 0))                                 AS i5_transfer_ledger_mismatch,

    -- I6
    (SELECT COUNT(*) FROM transfer WHERE status = 'IN_PROGRESS')              AS i6_in_progress_transfers,

    -- I7
    (SELECT COUNT(*)
       FROM (SELECT DISTINCT ON (account_id) account_id, balance_after
               FROM ledger_entry
              ORDER BY account_id, id DESC) last
       JOIN account a ON a.id = last.account_id
      WHERE a.balance <> last.balance_after)                                  AS i7_balance_after_mismatch;
