#!/usr/bin/env bash
# 실험 ② 멱등성: 멱등키 처리 방식 × 재전송 시나리오 × 반복을 돌리고 결과를 JSON 으로 남긴다.
#
#   scripts/exp2.sh                          기본(3방식 × 4시나리오 × 3회)
#   REPS=1 DURATION=5s scripts/exp2.sh       빠른 확인
#   MODES=DB_UNIQUE SCENARIOS=timeout scripts/exp2.sh
#
# 방식: NONE(키 무시) | CHECK_THEN_INSERT(앱 조회 후 INSERT) | DB_UNIQUE(ON CONFLICT DO NOTHING)
# 시나리오: sequential | concurrent | mismatch | timeout   (k6/transfer-idempotency.js 참고)
# 락 방식은 PESSIMISTIC 고정: 잔액 갱신 손실(실험 ①)과 섞이지 않게 "중복 처리"만 본다.
#
# 핵심 측정값 = 중복 이체 = DB 의 COMPLETED 이체 수 - 클라이언트의 논리 요청 수.
# 중복 이체는 차변 = 대변이라 불변식 I1~I7 로는 안 잡힌다. 그래서 따로 센다.
# 결과: experiments/exp2/results/<실행시각>/  요약표: scripts/exp2-report.sh <그 폴더>
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT=$(pwd)

MODES=${MODES:-"NONE CHECK_THEN_INSERT DB_UNIQUE"}
SCENARIOS=${SCENARIOS:-"sequential concurrent mismatch timeout"}
REPS=${REPS:-3}
VUS=${VUS:-20}
DURATION=${DURATION:-20s}
RESEND=${RESEND:-3}
TIMEOUT=${TIMEOUT:-30ms}
TIMEOUT_HOT=${TIMEOUT_HOT:-5}   # timeout 시나리오는 출금 계좌를 좁혀 잠금 대기로 응답을 느리게 만든다
OUT_DIR="$ROOT/experiments/exp2/results/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT_DIR"
source scripts/lib/exp-common.sh
trap stop_app EXIT

ensure_port_free
build_jar
record_env "modes=$MODES scenarios=$SCENARIOS reps=$REPS vus=$VUS duration=$DURATION resend=$RESEND timeout=$TIMEOUT timeout_hot=$TIMEOUT_HOT lock_mode=PESSIMISTIC"

for mode in $MODES; do
  echo "==> $mode"
  start_app "$mode" --corebank.transfer.lock-mode=PESSIMISTIC --corebank.transfer.idempotency-mode="$mode"

  # JIT 워밍업(측정 제외)
  k6 run -q --log-output=none -e SCENARIO=sequential -e VUS=10 -e DURATION=5s -e OUT=/dev/null k6/transfer-idempotency.js >/dev/null

  for scenario in $SCENARIOS; do
    hot=1000
    [[ "$scenario" == "timeout" ]] && hot=$TIMEOUT_HOT
    for rep in $(seq 1 "$REPS"); do
      name="${mode}_${scenario}_r${rep}"
      wait_db_idle
      scripts/reset.sh >"$OUT_DIR/$name.reset.log" 2>&1

      k6 run -q --log-output=none -e SCENARIO="$scenario" -e HOT="$hot" -e VUS="$VUS" -e DURATION="$DURATION" \
        -e RESEND="$RESEND" -e TIMEOUT="$TIMEOUT" -e OUT="$OUT_DIR/$name.k6.json" \
        k6/transfer-idempotency.js >/dev/null
      wait_db_idle   # 타임아웃으로 끊긴 요청도 서버에서는 끝까지 처리된다. 그것까지 세야 한다.

      completed_rows=$(psql_value "SELECT COUNT(*) FROM transfer WHERE status = 'COMPLETED'")
      invariants=$(invariants_json "$OUT_DIR/$name.check.txt")

      jq --arg mode "$mode" --argjson rep "$rep" --argjson rows "$completed_rows" --argjson inv "$invariants" \
        '. + {mode: $mode, rep: $rep, completed_rows: $rows, duplicates: ($rows - .logical_requests),
              invariants: $inv, violated: ([$inv[] | select(. != 0)] | length > 0)}' \
        "$OUT_DIR/$name.k6.json" >"$OUT_DIR/$name.json"
      rm "$OUT_DIR/$name.k6.json"

      jq -c '{mode, scenario, rep, logical_requests, completed_rows, duplicates, created, replayed, key_conflict,
              server_error, timeout, lookup_found, resends, p95_ms: (.p95_ms | floor), violated}' "$OUT_DIR/$name.json"
    done
  done
  stop_app
done

wait_db_idle
scripts/reset.sh >/dev/null 2>&1
echo "==> 완료: $OUT_DIR"
scripts/exp2-report.sh "$OUT_DIR"
