#!/usr/bin/env bash
# 실험 ① 결과 요약: 방식 × 경합 정도별 중앙값 표(마크다운)를 출력하고 report.md 로 저장한다.
#   scripts/exp1-report.sh experiments/exp1/results/<실행시각>
set -euo pipefail

DIR=${1:?결과 폴더를 지정하세요}

jq -s -r '
  def median: sort | .[(length / 2 | floor)];
  group_by([.mode, .hot]) | sort_by(.[0].hot) | sort_by(.[0].mode)
  | (["방식", "HOT", "회차", "TPS", "p95(ms)", "성공", "낙관적 충돌", "잠금 충돌", "잔액 부족", "데드락", "위반 회차", "I1 차액", "I4 계좌", "I7 계좌"] | "| " + join(" | ") + " |"),
    ("|" + ([range(14) | "---"] | join("|")) + "|"),
    (.[] | [
      .[0].mode, .[0].hot, length,
      ([.[].rps] | median | floor),
      ([.[].p95_ms] | median | floor),
      ([.[].completed] | median),
      ([.[].optimistic_conflict] | median),
      ([.[].lock_conflict] | median),
      ([.[].insufficient] | median),
      ([.[].deadlocks] | median),
      "\([.[] | select(.violated)] | length)/\(length)",
      ([.[].invariants.i1_total_diff] | median),
      ([.[].invariants.i4_mismatch_accounts] | median),
      ([.[].invariants.i7_balance_after_mismatch] | median)
    ] | map(tostring) | "| " + join(" | ") + " |")
' "$DIR"/*_r*.json | tee "$DIR/report.md"
echo
echo "값은 회차 중앙값. 위반 회차 = 불변식 I1~I7 중 하나라도 0이 아닌 회차 수."
