#!/usr/bin/env bash
# 실험 ① 동시 이체 정합성: 락 방식 × 경합 정도 × 반복을 돌리고 결과를 JSON 으로 남긴다.
#
#   scripts/exp1.sh                                기본 매트릭스(4방식 × HOT 1/10/100/1000 × 3회)
#   MODES="PESSIMISTIC PESSIMISTIC_UNORDERED" HOTS="2 10" BIDIR=true scripts/exp1.sh   데드락 재현
#   REPS=1 DURATION=5s scripts/exp1.sh             빠른 확인
#
# 방식: NONE | OPTIMISTIC(재시도 0) | OPTIMISTIC_RETRY(재시도 3) | PESSIMISTIC | PESSIMISTIC_UNORDERED
# 매 회차 전에 scripts/reset.sh 로 seed 상태로 되돌리고, 끝나면 불변식(I1~I7)과 데드락 수를 기록한다.
# 결과: experiments/exp1/results/<실행시각>/  요약표: scripts/exp1-report.sh <그 폴더>
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT=$(pwd)

MODES=${MODES:-"NONE OPTIMISTIC OPTIMISTIC_RETRY PESSIMISTIC"}
HOTS=${HOTS:-"1 10 100 1000"}
REPS=${REPS:-3}
BIDIR=${BIDIR:-false}
VUS=${VUS:-50}
DURATION=${DURATION:-20s}
AMOUNT=${AMOUNT:-100}
OPTIMISTIC_RETRIES=${OPTIMISTIC_RETRIES:-3}
OUT_DIR="$ROOT/experiments/exp1/results/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT_DIR"
source scripts/lib/exp-common.sh
trap stop_app EXIT

ensure_port_free
build_jar
record_env "modes=$MODES hots=$HOTS reps=$REPS bidir=$BIDIR vus=$VUS duration=$DURATION amount=$AMOUNT optimistic_retries=$OPTIMISTIC_RETRIES"

for mode in $MODES; do
  echo "==> $mode"
  lock_mode=$mode
  retries=0
  if [[ "$mode" == "OPTIMISTIC_RETRY" ]]; then
    lock_mode=OPTIMISTIC
    retries=$OPTIMISTIC_RETRIES
  fi
  start_app "$mode" --corebank.transfer.lock-mode="$lock_mode" --corebank.transfer.optimistic-max-retries="$retries"

  # JIT 워밍업(측정 제외). 데이터는 아래 회차마다 reset 으로 되돌린다.
  k6 run -q --log-output=none -e HOT=1000 -e VUS=10 -e DURATION=5s -e OUT=/dev/null k6/transfer-contention.js >/dev/null

  for hot in $HOTS; do
    for rep in $(seq 1 "$REPS"); do
      name="${mode}_hot${hot}_r${rep}"
      wait_db_idle
      scripts/reset.sh >"$OUT_DIR/$name.reset.log" 2>&1

      deadlocks_before=$(psql_value "SELECT deadlocks FROM pg_stat_database WHERE datname = 'corebank'")
      k6 run -q --log-output=none -e HOT="$hot" -e BIDIR="$BIDIR" -e VUS="$VUS" -e DURATION="$DURATION" -e AMOUNT="$AMOUNT" \
        -e OUT="$OUT_DIR/$name.k6.json" k6/transfer-contention.js >/dev/null
      wait_db_idle   # 남은 요청까지 끝나야 불변식·데드락 수가 확정된다
      sleep 1        # 통계 수집기 반영 대기
      deadlocks_after=$(psql_value "SELECT deadlocks FROM pg_stat_database WHERE datname = 'corebank'")

      invariants=$(invariants_json "$OUT_DIR/$name.check.txt")

      jq --arg mode "$mode" --argjson rep "$rep" --argjson deadlocks $((deadlocks_after - deadlocks_before)) \
        --argjson inv "$invariants" \
        '. + {mode: $mode, rep: $rep, deadlocks: $deadlocks, invariants: $inv,
              violated: ([$inv[] | select(. != 0)] | length > 0)}' \
        "$OUT_DIR/$name.k6.json" >"$OUT_DIR/$name.json"
      rm "$OUT_DIR/$name.k6.json"

      jq -c '{mode, hot, rep, rps: (.rps | floor), p95_ms: (.p95_ms | floor), completed, optimistic_conflict,
              lock_conflict, insufficient, deadlocks, violated}' "$OUT_DIR/$name.json"
    done
  done
  stop_app
done

# 마지막 회차 데이터가 남아 있으므로 seed 상태로 되돌린다.
wait_db_idle
scripts/reset.sh >/dev/null 2>&1
echo "==> 완료: $OUT_DIR"
scripts/exp1-report.sh "$OUT_DIR"
