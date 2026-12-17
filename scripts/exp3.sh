#!/usr/bin/env bash
# 실험 ③ 대사 배치: chunk 크기 비교 + 중단 후 재시작/재실행 비교.
#
#   scripts/exp3-data.sh     (먼저 1회: 데이터 100만 건 + 불일치 150건 + 대외 파일)
#   scripts/exp3.sh          chunk 100/1000/10000 × 3회, 재시작 3방식 × 3회
#   REPS=1 CHUNKS=1000 scripts/exp3.sh
#
# 재시작 비교(모두 ledgerRecon 의 FAIL_AT 번째 거래에서 장애 주입 후 2차 실행):
#   restart          같은 식별 파라미터로 재실행 → Spring Batch 가 마지막 커밋 지점부터 이어서 처리
#   rerun            새 실행(run 변경) + prepare 가 이전 결과 삭제 → 처음부터 다시 처리
#   rerun_nocleanup  새 실행 + 이전 결과를 지우지 않음 → 결과 중복(깨지는 버전)
#
# 배치는 업무 데이터를 바꾸지 않으므로(대사 결과 테이블만 씀) 회차마다 데이터를 다시 만들지 않는다.
# 결과: experiments/exp3/results/<실행시각>/  요약표: scripts/exp3-report.sh <그 폴더>
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT=$(pwd)

SETTLE_DATE=${SETTLE_DATE:-2026-12-01}
CHUNKS=${CHUNKS:-"100 1000 10000"}
RESTART_MODES=${RESTART_MODES:-"restart rerun rerun_nocleanup"}
RESTART_CHUNK=${RESTART_CHUNK:-1000}
REPS=${REPS:-3}
FILE="$ROOT/experiments/exp3/data/external_${SETTLE_DATE//-/}.csv"
OUT_DIR="$ROOT/experiments/exp3/results/$(date +%Y%m%d-%H%M%S)"
TAG=$(date +%H%M%S)   # run 파라미터 접미사: 이전 측정 세션의 JobInstance 와 겹치지 않게
mkdir -p "$OUT_DIR"
source scripts/lib/exp-common.sh

expected=$(psql_value "SELECT COUNT(*) FROM exp3_expected" 2>/dev/null || echo 0)
if [[ ! -f "$FILE" || "$expected" != "150" ]]; then
  echo "실험 데이터가 없습니다. 먼저 scripts/exp3-data.sh 를 실행하세요." >&2
  exit 1
fi
TX_COUNT=$(psql_value "SELECT COUNT(DISTINCT tx_id) FROM ledger_entry WHERE tx_date = '$SETTLE_DATE'")
FAIL_AT=${FAIL_AT:-$((TX_COUNT / 2))}

build_jar
record_env "settle_date=$SETTLE_DATE tx_count=$TX_COUNT file_lines=$(($(wc -l <"$FILE") - 1)) chunks=$CHUNKS restart_modes=$RESTART_MODES restart_chunk=$RESTART_CHUNK fail_at=$FAIL_AT reps=$REPS"

# run_job <로그 이름> <chunk> <run> [추가 Job 파라미터...]  → 마지막 JobExecution 요약 JSON 출력
run_job() {
  local log=$1 chunk=$2 run=$3
  shift 3
  java -jar "$JAR" --spring.profiles.active=batch \
    settleDate="$SETTLE_DATE",java.time.LocalDate externalFile="$FILE" \
    chunkSize="$chunk",java.lang.Long run="$run" "$@" >"$OUT_DIR/$log.log" 2>&1 || true
  psql_value "
    SELECT json_build_object(
      'job_execution_id', je.job_execution_id,
      'status', je.status,
      'seconds', round(EXTRACT(EPOCH FROM (je.end_time - je.start_time))::numeric, 2),
      'steps', (SELECT json_object_agg(se.step_name, json_build_object(
                  'status', se.status, 'read', se.read_count, 'write', se.write_count,
                  'filter', se.filter_count, 'commit', se.commit_count,
                  'seconds', round(EXTRACT(EPOCH FROM (se.end_time - se.start_time))::numeric, 2)))
                FROM batch_step_execution se WHERE se.job_execution_id = je.job_execution_id))
    FROM batch_job_execution je
    WHERE je.job_execution_id = (SELECT MAX(job_execution_id) FROM batch_job_execution)"
}

evaluate() {
  docker exec -i "$CONTAINER" psql -U corebank -d corebank -X -q -A -t -v d="$SETTLE_DATE" <scripts/sql/exp3-eval.sql
}

echo "==> chunk 크기 비교"
for chunk in $CHUNKS; do
  for rep in $(seq 1 "$REPS"); do
    name="chunk${chunk}_r${rep}"
    exec1=$(run_job "$name" "$chunk" "chunk$chunk-r$rep-$TAG")
    jq -n --arg scenario chunk --argjson chunk "$chunk" --argjson rep "$rep" \
      --argjson e1 "$exec1" --argjson eval "$(evaluate)" \
      '{scenario: $scenario, chunk: $chunk, rep: $rep, executions: [$e1], eval: $eval}' >"$OUT_DIR/$name.json"
    jq -c '{scenario, chunk, rep, status: .executions[0].status, seconds: .executions[0].seconds,
            detected: .eval.detected, duplicate_rows: .eval.duplicate_rows}' "$OUT_DIR/$name.json"
  done
done

echo "==> 중단 후 재시작/재실행 비교 (chunk $RESTART_CHUNK, ${FAIL_AT}번째 거래에서 장애)"
for mode in $RESTART_MODES; do
  for rep in $(seq 1 "$REPS"); do
    name="${mode}_r${rep}"
    run1="$mode-r$rep-$TAG"
    exec1=$(run_job "$name.1" "$RESTART_CHUNK" "$run1" failAtItem="$FAIL_AT",java.lang.Long,false)
    case $mode in
      restart)         exec2=$(run_job "$name.2" "$RESTART_CHUNK" "$run1") ;;
      rerun)           exec2=$(run_job "$name.2" "$RESTART_CHUNK" "$run1-again") ;;
      rerun_nocleanup) exec2=$(run_job "$name.2" "$RESTART_CHUNK" "$run1-again" cleanup=false,java.lang.String,false) ;;
    esac
    jq -n --arg scenario "$mode" --argjson chunk "$RESTART_CHUNK" --argjson rep "$rep" \
      --argjson e1 "$exec1" --argjson e2 "$exec2" --argjson eval "$(evaluate)" \
      '{scenario: $scenario, chunk: $chunk, rep: $rep, executions: [$e1, $e2], eval: $eval}' >"$OUT_DIR/$name.json"
    jq -c '{scenario, rep, first: .executions[0].status, second: .executions[1].status,
            second_ledger_read: .executions[1].steps.ledgerReconStep.read, detected: .eval.detected,
            duplicate_rows: .eval.duplicate_rows}' "$OUT_DIR/$name.json"
  done
done

echo "==> 완료: $OUT_DIR"
echo "    데이터는 불일치가 주입된 상태로 남아 있습니다. 다른 실험 전에 scripts/reset.sh"
scripts/exp3-report.sh "$OUT_DIR"
