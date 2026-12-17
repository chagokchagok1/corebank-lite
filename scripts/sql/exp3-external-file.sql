-- 실험 ③ 가상 대외기관 결과 파일(CSV)을 표준출력으로 낸다. exp3_expected 의 대외 유형을 반영한다.
-- 변수: d = 거래일.  실행: psql -v d=... < 이 파일 > external.csv
COPY (
    SELECT tx_ref, amount, result_code, processed_at
    FROM (
        -- 당일 완료 이체(누락 유형 제외, 금액 불일치 유형은 +10원)
        SELECT t.idempotency_key AS tx_ref,
               t.amount + CASE WHEN e.mismatch_type = 'AMOUNT_MISMATCH' THEN 10 ELSE 0 END AS amount,
               '0000' AS result_code,
               to_char(t.completed_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD"T"HH24:MI:SS"+09:00"') AS processed_at,
               t.id AS ord, 0 AS dup
        FROM transfer t
        LEFT JOIN exp3_expected e ON e.transfer_id = t.id AND e.source = 'EXTERNAL'
        WHERE t.status = 'COMPLETED'
          AND t.completed_at >= (:'d'::date)::timestamp AT TIME ZONE 'Asia/Seoul'
          AND t.completed_at <  (:'d'::date + 1)::timestamp AT TIME ZONE 'Asia/Seoul'
          AND e.mismatch_type IS DISTINCT FROM 'MISSING_IN_EXTERNAL'
        UNION ALL
        -- 중복 수신
        SELECT t.idempotency_key, t.amount, '0000',
               to_char(t.completed_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD"T"HH24:MI:SS"+09:00"'),
               t.id, 1
        FROM transfer t
        JOIN exp3_expected e ON e.transfer_id = t.id AND e.mismatch_type = 'DUPLICATE_IN_EXTERNAL'
        UNION ALL
        -- 우리 쪽에 없는 거래
        SELECT e.tx_ref, 5000, '0000', to_char(:'d'::date, 'YYYY-MM-DD') || 'T23:59:59+09:00', 9223372036854775807, 0
        FROM exp3_expected e
        WHERE e.mismatch_type = 'MISSING_IN_INTERNAL'
    ) x
    ORDER BY ord, dup
) TO STDOUT WITH (FORMAT csv, HEADER);
