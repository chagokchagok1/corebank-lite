#!/usr/bin/env bash
# 실험 ② 결과 요약: 방식 × 시나리오별 중앙값 표(마크다운)를 출력하고 report.md 로 저장한다.
#   scripts/exp2-report.sh experiments/exp2/results/<실행시각>
set -euo pipefail

DIR=${1:?결과 폴더를 지정하세요}

jq -s -r '
  def median: sort | .[(length / 2 | floor)];
  def order: {"sequential": 0, "concurrent": 1, "mismatch": 2, "timeout": 3}[.] // 9;
  group_by([.mode, .scenario]) | sort_by(.[0].scenario | order) | sort_by(.[0].mode)
  | (["방식", "시나리오", "회차", "논리 요청", "처리된 이체", "중복 이체", "중복률(%)", "신규 응답", "재전송 응답", "409 키 충돌", "500", "타임아웃", "원거래 조회 성공", "재전송", "p95(ms)", "불변식 위반 회차"] | "| " + join(" | ") + " |"),
    ("|" + ([range(16) | "---"] | join("|")) + "|"),
    (.[] | [
      .[0].mode, .[0].scenario, length,
      ([.[].logical_requests] | median),
      ([.[].completed_rows] | median),
      ([.[].duplicates] | median),
      ([.[] | if .logical_requests > 0 then (.duplicates * 1000 / .logical_requests | floor) / 10 else 0 end] | median),
      ([.[].created] | median),
      ([.[].replayed] | median),
      ([.[].key_conflict] | median),
      ([.[].server_error] | median),
      ([.[].timeout] | median),
      ([.[].lookup_found] | median),
      ([.[].resends] | median),
      ([.[].p95_ms] | median | floor),
      "\([.[] | select(.violated)] | length)/\(length)"
    ] | map(tostring) | "| " + join(" | ") + " |")
' "$DIR"/*_r*.json | tee "$DIR/report.md"
echo
echo "값은 회차 중앙값. 중복 이체 = 처리된 이체(COMPLETED) - 논리 요청. 불변식은 중복 이체를 잡지 못한다(차변 = 대변)."
