# 실험 실행 스크립트 공통 함수. scripts/exp*.sh 에서 source 한다.
# 전제: 레포 루트에서 실행, ROOT·OUT_DIR 이 설정되어 있음.

PORT=8081
CONTAINER=corebank-postgres
APP_PID=""

psql_value() {
  docker exec -i "$CONTAINER" psql -U corebank -d corebank -X -q -A -t -c "$1"
}

# k6 가 끝나도 서버에는 잠금 대기 중인 요청이 남을 수 있다(데드락·타임아웃 재현 시 30초 이상).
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

ensure_port_free() {
  if curl -sf "http://localhost:$PORT/actuator/health" >/dev/null 2>&1; then
    echo "포트 $PORT 에 이미 앱이 떠 있습니다. 끄고 다시 실행하세요." >&2
    exit 1
  fi
}

build_jar() {
  echo "==> bootJar 빌드"
  (cd core-api && ./gradlew -q bootJar -x test)
  JAR=$(ls core-api/build/libs/*-SNAPSHOT.jar | grep -v plain | head -1)
}

# start_app <로그 제목> <spring 인자...>
start_app() {
  local title=$1
  shift
  echo "---- $title ($*)" >>"$OUT_DIR/app.log"
  java -jar "$JAR" --spring.profiles.active=perf "$@" >>"$OUT_DIR/app.log" 2>&1 &
  APP_PID=$!
  for _ in $(seq 1 60); do
    if curl -sf "http://localhost:$PORT/actuator/health" >/dev/null 2>&1; then
      return 0
    fi
    sleep 1
  done
  echo "앱이 60초 안에 뜨지 않았습니다. $OUT_DIR/app.log 확인" >&2
  exit 1
}

stop_app() {
  if [[ -n "$APP_PID" ]] && kill -0 "$APP_PID" 2>/dev/null; then
    kill "$APP_PID"
    wait "$APP_PID" 2>/dev/null || true
  fi
  APP_PID=""
}

# 측정 환경 기록(README 에 옮겨 적는다). 인자는 실험 조건 한 줄.
record_env() {
  {
    echo "date=$(date '+%Y-%m-%d %H:%M:%S')"
    echo "commit=$(git rev-parse --short HEAD)$(git diff --quiet HEAD -- core-api k6 scripts || echo ' (+uncommitted)')"
    echo "cpu=$(sysctl -n machdep.cpu.brand_string 2>/dev/null || uname -m) ($(sysctl -n hw.ncpu 2>/dev/null) cores)"
    echo "ram_gb=$(($(sysctl -n hw.memsize 2>/dev/null || echo 0) / 1024 / 1024 / 1024))"
    echo "jdk=$(java -version 2>&1 | head -1)"
    echo "postgres=$(psql_value 'SHOW server_version')"
    echo "hikari_pool=10"
    echo "k6=$(k6 version | head -1)"
    echo "$1"
  } >"$OUT_DIR/env.txt"
  cat "$OUT_DIR/env.txt"
}

# 불변식 검사 결과를 JSON 객체로 출력한다. invariants_json <check 출력 파일>
invariants_json() {
  scripts/check.sh >"$1" 2>&1 || true
  grep -E '^i[0-9]_' "$1" | jq -R 'split("=") | {(.[0]): (.[1] | tonumber)}' | jq -s 'add'
}
