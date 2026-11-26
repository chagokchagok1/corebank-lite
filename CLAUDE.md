# corebank-lite — Claude Code 작업 규칙

## 프로젝트 목적
금융 계정계의 핵심 문제(동시 이체 정합성, 멱등성, 정산 배치, 조회 성능)를
**재현 → 비교 → 측정 → 한계 기록**으로 보여주는 포트폴리오. 목표 직무: Java/Spring 서버 개발자(금융 SI 포함).
실무 대규모 트래픽 경험이 없으므로 "규모를 가정·재현·측정하고 한계를 아는 사람"임을 증명하는 게 핵심이다.

## 역할 분담 (중요)
- **핵심 로직(이체, 락, 멱등성, 배치)은 사용자가 직접 작성한다.** Claude는 먼저 구현하지 말고 설계 질문·리뷰·버그 지적을 한다.
- Claude가 직접 해도 되는 것: docker/psql/gradle 실행, 테스트·부하 스크립트(k6), seed/reset 스크립트, 불변식 검증, 문서 정리, 보일러플레이트(DTO, 설정).
- 사용자가 막혔거나 명시적으로 요청하면 구현을 도와도 된다.

## 기술 스택
Java 17, Spring Boot 3.x, **MyBatis**(SQL 중심, 금융 SI 방식), PostgreSQL 16(Docker Compose), Spring Batch, k6, EXPLAIN ANALYZE, Actuator+Micrometer, Swagger. Redis/Kafka는 개념만(선택).

## 규칙
- 모든 실험 직후 `db/invariants.sql` 실행, 위반 0건이어야 한다. 위반 시 결과를 README에 그대로 기록한다.
- 같은 시나리오를 "깨지는 버전 → 개선 버전"으로 재측정한다. 조건당 3회 반복, 중앙값 기록.
- 금액은 BIGINT(원). 소수 타입 금지.
- `account.balance`에 `CHECK (balance >= 0)`를 처음엔 넣지 않는다(실험 ① 재현용). `ledger_entry` 조회 인덱스는 실험 ④ 전까지 만들지 않는다.
- 실험 종료일마다 README에 `문제 → 비교 조건 → 측정값 → 한계`를 쓴다. 측정 환경(CPU/RAM/JDK/PG 버전/커넥션 풀)도 기록.
- 가상 데이터·로컬 환경 기준임을 문서에 명시한다. 실제 금융사 자료는 쓰지 않는다.
- 사용자는 간결·직접적인 한국어 답변을 선호한다. 길게 설명하지 말고 바로 쓸 수 있는 형태로.

## 현재 상태 (2026-11-26)
- Phase 0 완료: `docs/requirements.md`, `db/schema.sql`, `db/invariants.sql`, `docker-compose.yml`, README. SQL은 임시 PostgreSQL 16에서 검증함(정상 데이터 0, 일부러 깬 데이터는 위반 검출).
- **미확인:** `docker compose up -d`는 아직 실제로 실행해 본 적 없음. 첫 작업으로 확인할 것.
- 미작성: seed/reset 스크립트(고객 1,000 / 계좌 2,000 / 계좌당 1,000,000원 + `account_initial` 스냅샷), Spring Boot 프로젝트.
- 일정은 약 하루 밀린 상태(원래 11/25 Phase 0).

## 다음 할 일
1. `docker compose up -d` 검증, seed/reset 스크립트 작성
2. Spring Initializr: Java 17, Boot 3.x, Web, MyBatis, PostgreSQL Driver, Validation (+ Swagger)
3. 11/27 고객·계좌 API → 입출금·원장 분개 → 이체 API → 통합 테스트
자세한 실험과 일정은 `docs/plan.md`.

## 보류 중인 별도 프로젝트 (삭제 금지)
"AI 기획·QA 문서 자동화"(RAG+LLM+백엔드)는 보류일 뿐 폐기가 아니다. 이 레포와 무관하지만 관련 계획·메모를 지우거나 제안하지 말 것.
