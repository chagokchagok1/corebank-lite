#!/usr/bin/env bash
# 실험 전 초기화: 데이터 비우기 → seed → 불변식 검사
#
#   scripts/reset.sh            데이터만 초기화(TRUNCATE). 스키마는 그대로.
#   scripts/reset.sh --schema   볼륨까지 삭제 후 재생성(db/schema.sql 재적용). 스키마를 고쳤을 때 사용.
set -euo pipefail

cd "$(dirname "$0")/.."
CONTAINER=corebank-postgres
PSQL=(docker exec -i "$CONTAINER" psql -U corebank -d corebank -v ON_ERROR_STOP=1 -q)

wait_db() {
  # 초기화 중 임시 서버는 TCP를 열지 않으므로, TCP 응답을 기준으로 준비 완료를 판단한다.
  for _ in $(seq 1 60); do
    if docker exec "$CONTAINER" pg_isready -h 127.0.0.1 -U corebank -d corebank >/dev/null 2>&1; then
      return 0
    fi
    sleep 1
  done
  echo "DB가 60초 안에 준비되지 않았습니다." >&2
  exit 1
}

if [[ "${1:-}" == "--schema" ]]; then
  echo "==> 볼륨 삭제 후 재생성 (db/schema.sql 재적용)"
  docker compose down -v
  docker compose up -d
  wait_db
else
  docker compose up -d >/dev/null
  wait_db
  echo "==> 데이터 초기화"
  "${PSQL[@]}" <<'SQL'
TRUNCATE recon_mismatch, recon_external_staging, settlement, ledger_entry, transfer, account_initial, account, customer RESTART IDENTITY CASCADE;
ALTER SEQUENCE account_no_seq RESTART WITH 1;
SQL
fi

echo "==> seed"
"${PSQL[@]}" < scripts/seed.sql

echo "==> 불변식 검사"
scripts/check.sh
