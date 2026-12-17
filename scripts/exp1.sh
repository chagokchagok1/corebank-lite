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
PORT=8081
CONTAINER=corebank-postgres

OUT_DIR="$ROOT/experiments/exp1/results/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT_DIR"
APP_LOG="$OUT_DIR/app.log"
APP_PID=""

psql_value() {
  docker exec -i "$CONTAINER" psql -U corebank -d corebank -X -q -A -t -c "$1"
}

# k6 가 끝나도 서버에는 잠금 대기 중인 요청이 남을 수 있다(데드락 재현 시 30초 이상).
# 그 상태에서 reset 의 TRUNCATE 를 돌리면 남은 트랜잭션과 데드락이 나므로, 앱 세션이 모두 쉴 때까지 기다린다.
wait_db_idle() {
  for _ in $(seq 1 120); do
    busy=$(psql_value "SELECT COUNT(*) FROM pg_stat_activity
                        WHERE datname = 'corebank' AND pid <> pg_backend_pid()
                          AND backend_type = 'client backend' AND state <> 'idle'")
    [[ "$busy" == "0" ]] && return 0
    sleep 1
  done
  echo "DB 세션이 120초 안에 끝나지 않았습니다." >&2
  exit 1
}

stop_app() {
  if [[ -n "$APP_PID" ]] && kill -0 "$APP_PID" 2>/dev/null; then
    kill "$APP_PID"
    wait "$APP_PID" 2>/dev/null || true
  fi
  APP_PID=""
}
trap stop_app EXIT

start_app() {
  local mode=$1 lock_mode=$1 retries=0
  if [[ "$mode" == "OPTIMISTIC_RETRY" ]]; then
    lock_mode=OPTIMISTIC
    retries=$OPTIMISTIC_RETRIES
  fi
  echo "---- $mode (lock-mode=$lock_mode, retries=$retries)" >>"$APP_LOG"
  java -jar "$JAR" --spring.profiles.active=perf \
    --corebank.transfer.lock-mode="$lock_mode" \
    --corebank.transfer.optimistic-max-retries="$retries" >>"$APP_LOG" 2>&1 &
  APP_PID=$!
  for _ in $(seq 1 60); do
    if curl -sf "http://localhost:$PORT/actuator/health" >/dev/null 2>&1; then
      return 0
    fi
    sleep 1
  done
  echo "앱이 60초 안에 뜨지 않았습니다. $APP_LOG 확인" >&2
  exit 1
}

if curl -sf "http://localhost:$PORT/actuator/health" >/dev/null 2>&1; then
  echo "포트 $PORT 에 이미 앱이 떠 있습니다. 끄고 다시 실행하세요." >&2
  exit 1
fi

echo "==> bootJar 빌드"
(cd core-api && ./gradlew -q bootJar -x test)
JAR=$(ls core-api/build/libs/*-SNAPSHOT.jar | grep -v plain | head -1)

# 측정 환경 기록(README 에 옮겨 적는다)
{
  echo "date=$(date '+%Y-%m-%d %H:%M:%S')"
  echo "cpu=$(sysctl -n machdep.cpu.brand_string 2>/dev/null || uname -m) ($(sysctl -n hw.ncpu 2>/dev/null) cores)"
  echo "ram_gb=$(( $(sysctl -n hw.memsize 2>/dev/null || echo 0) / 1024 / 1024 / 1024 ))"
  echo "jdk=$(java -version 2>&1 | head -1)"
  echo "postgres=$(psql_value 'SHOW server_version')"
  echo "hikari_pool=10"
  echo "k6=$(k6 version | head -1)"
  echo "modes=$MODES hots=$HOTS reps=$REPS bidir=$BIDIR vus=$VUS duration=$DURATION amount=$AMOUNT optimistic_retries=$OPTIMISTIC_RETRIES"
} >"$OUT_DIR/env.txt"
cat "$OUT_DIR/env.txt"

for mode in $MODES; do
  echo "==> $mode"
  start_app "$mode"

  # JIT 워밍업(측정 제외). 데이터는 아래 회차마다 reset 으로 되돌린다.
  k6 run -q -e HOT=1000 -e VUS=10 -e DURATION=5s -e OUT=/dev/null k6/transfer-contention.js >/dev/null

  for hot in $HOTS; do
    for rep in $(seq 1 "$REPS"); do
      name="${mode}_hot${hot}_r${rep}"
      wait_db_idle
      scripts/reset.sh >"$OUT_DIR/$name.reset.log" 2>&1

      deadlocks_before=$(psql_value "SELECT deadlocks FROM pg_stat_database WHERE datname = 'corebank'")
      k6 run -q -e HOT="$hot" -e BIDIR="$BIDIR" -e VUS="$VUS" -e DURATION="$DURATION" -e AMOUNT="$AMOUNT" \
        -e OUT="$OUT_DIR/$name.k6.json" k6/transfer-contention.js >/dev/null
      wait_db_idle   # 남은 요청까지 끝나야 불변식·데드락 수가 확정된다
      sleep 1        # 통계 수집기 반영 대기
      deadlocks_after=$(psql_value "SELECT deadlocks FROM pg_stat_database WHERE datname = 'corebank'")

      scripts/check.sh >"$OUT_DIR/$name.check.txt" 2>&1 || true
      invariants=$(grep -E '^i[0-9]_' "$OUT_DIR/$name.check.txt" \
        | jq -R 'split("=") | {(.[0]): (.[1] | tonumber)}' | jq -s 'add')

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
