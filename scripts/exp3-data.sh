#!/usr/bin/env bash
# 실험 ③ 데이터 준비: reset → 이체 N건·원장 2N건 생성(불변식 0 확인) → 불일치 150건 주입 → 대외 결과 파일 생성
#
#   scripts/exp3-data.sh                       기본: 2026-12-01, 1,000,000건
#   N=10000 SETTLE_DATE=2026-12-02 scripts/exp3-data.sh
#
# 결과: experiments/exp3/data/external_<날짜>.csv, DB 의 exp3_expected(정답지)
# 주의: 원장 주입으로 불변식이 깨진 상태로 끝난다(의도). 실험이 끝나면 scripts/reset.sh
set -euo pipefail

cd "$(dirname "$0")/.."
SETTLE_DATE=${SETTLE_DATE:-2026-12-01}
N=${N:-1000000}
CONTAINER=corebank-postgres
PSQL=(docker exec -i "$CONTAINER" psql -U corebank -d corebank -X -q -v ON_ERROR_STOP=1 -v d="$SETTLE_DATE" -v n="$N")
DATA_DIR=experiments/exp3/data
FILE="$DATA_DIR/external_${SETTLE_DATE//-/}.csv"
mkdir -p "$DATA_DIR"

echo "==> reset"
scripts/reset.sh >/dev/null

echo "==> 이체 ${N}건 생성 ($SETTLE_DATE)"
time "${PSQL[@]}" < scripts/sql/exp3-generate.sql

echo "==> 생성 직후 불변식(0 이어야 함)"
scripts/check.sh

echo "==> 불일치 주입"
"${PSQL[@]}" < scripts/sql/exp3-inject.sql

echo "==> 대외 결과 파일 생성: $FILE"
"${PSQL[@]}" < scripts/sql/exp3-external-file.sql > "$FILE"
echo "$(($(wc -l < "$FILE") - 1)) 줄"

echo "==> 주입 후 불변식(원장 훼손 50건이 검출되어야 함)"
scripts/check.sh || true
