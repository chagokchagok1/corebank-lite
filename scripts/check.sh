#!/usr/bin/env bash
# 불변식 검사: db/invariants.sql 을 실행하고 모든 값이 0이면 PASS, 아니면 FAIL(종료 코드 1)
set -euo pipefail

cd "$(dirname "$0")/.."
CONTAINER=corebank-postgres

result=$(docker exec -i "$CONTAINER" psql -U corebank -d corebank -v ON_ERROR_STOP=1 -X -q -A -F '=' -x \
  < db/invariants.sql)

echo "$result"

if echo "$result" | awk -F'=' '$2 != "0" { bad = 1 } END { exit bad ? 0 : 1 }'; then
  echo "FAIL: 불변식 위반이 있습니다."
  exit 1
fi
echo "PASS: 불변식 위반 0"
