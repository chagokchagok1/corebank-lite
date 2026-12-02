# corebank-lite

금융 계정계의 핵심 문제(동시 이체 정합성, 중복 요청, 대량 정산 배치, 조회 성능)와
채널계 → 계정계 호출의 장애 전파를 **재현 → 비교 → 측정 → 한계 기록**하는 학습·포트폴리오 프로젝트.

```
[클라이언트/k6] → channel-api(채널계, MVP 이후) → core-api(계정계) → PostgreSQL
```

> 가상 데이터와 로컬 재현 환경 기준입니다. 실제 금융 운영 환경과는 규모·보안·규제가 다릅니다.

## 실험 상태

| # | 실험 | 상태 |
|---|---|---|
| 1 | 동시 이체 정합성 (락 없음 / 낙관적 / 비관적 / 락 순서 정렬) | 예정 |
| 2 | 멱등성 (중복 요청 방지) | 예정 |
| 3 | 일 대사·정산 배치 (chunk 크기, 재시작) | 예정 |
| 4 | 거래내역 조회 성능 (인덱스, 커서 페이징) | 예정 |
| 6 | 채널→계정 장애 전파 (타임아웃 / 서킷브레이커, 선택) | 예정 |

각 실험은 `문제 → 비교 조건 → 측정값 → 한계 → 금융 SI 대응 개념` 순으로 이 표 아래에 요약을 추가한다.
(5번 이체 알림 비동기는 6번으로 대체하여 제외)

## 실행

```bash
docker compose up -d          # PostgreSQL 16 (db/schema.sql 자동 적용, 볼륨 최초 생성 시에만)
scripts/reset.sh              # 데이터 초기화 → seed → 불변식 검사
scripts/reset.sh --schema     # 스키마 변경 후: 볼륨 재생성 → seed → 불변식 검사
scripts/check.sh              # 불변식 검사만 (모든 실험 직후)
cd core-api && ./gradlew bootRun   # core-api :8081, Swagger: /swagger-ui.html
```

## 구성

- `docs/requirements.md` 요구사항 정의서 · `docs/plan.md` 실험·일정 계획
- `docs/erd.md` ERD·테이블 정의서 · `docs/functional-spec.md` 기능 명세서(API 단위)
- `db/schema.sql` 테이블 정의 · `db/invariants.sql` 정합성 검증 SQL(I1~I7, 모든 실험 직후 실행)
- `scripts/` seed·reset·check 스크립트
- `docs/roadmap.md` 단계별 로드맵
- 실험 시나리오 명세는 별도 문서(실험 시나리오 명세서) 참고

## 측정 환경 (실험 시 기록)

CPU / RAM / OS / JDK / PostgreSQL 버전 / 커넥션 풀 크기 / 앱 설정
