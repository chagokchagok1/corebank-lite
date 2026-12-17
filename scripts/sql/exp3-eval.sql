-- 실험 ③ 검출 정확도 평가(JSON 한 줄). 변수: d = 거래일
-- detected = 정답지와 (source, 유형, tx_ref) 가 일치하는 검출 수, false_positive = 정답지에 없는 검출,
-- duplicate_rows = 같은 불일치가 2번 이상 기록된 초과 행 수, staging_dup_lines = 같은 파일 줄이 2번 이상 적재된 초과 행 수
WITH found AS (
    SELECT source, mismatch_type, tx_ref, COUNT(*) AS c
    FROM recon_mismatch
    WHERE settle_date = :'d'
    GROUP BY 1, 2, 3
)
SELECT json_build_object(
    'expected',          (SELECT COUNT(*) FROM exp3_expected),
    'detected',          (SELECT COUNT(*) FROM found f JOIN exp3_expected e USING (source, mismatch_type, tx_ref)),
    'false_positive',    (SELECT COUNT(*) FROM found f
                           WHERE NOT EXISTS (SELECT 1 FROM exp3_expected e
                                             WHERE (e.source, e.mismatch_type, e.tx_ref) = (f.source, f.mismatch_type, f.tx_ref))),
    'mismatch_rows',     (SELECT COUNT(*) FROM recon_mismatch WHERE settle_date = :'d'),
    'duplicate_rows',    (SELECT COALESCE(SUM(c - 1), 0) FROM found),
    'staging_rows',      (SELECT COUNT(*) FROM recon_external_staging WHERE settle_date = :'d'),
    'staging_dup_lines', (SELECT COUNT(*) - COUNT(DISTINCT line_no) FROM recon_external_staging WHERE settle_date = :'d'),
    'by_type',           (SELECT json_object_agg(mismatch_type, json_build_object('expected', n, 'detected', d))
                          FROM (SELECT e.mismatch_type, COUNT(*) AS n,
                                       COUNT(*) FILTER (WHERE EXISTS (SELECT 1 FROM found f
                                           WHERE (f.source, f.mismatch_type, f.tx_ref) = (e.source, e.mismatch_type, e.tx_ref))) AS d
                                FROM exp3_expected e GROUP BY 1) t)
);
