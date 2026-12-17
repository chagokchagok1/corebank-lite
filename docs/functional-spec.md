# 기능 명세서 (v0.2, 2026-11-27)

> 요구사항 정의서(`requirements.md` v0.2)의 F-01 ~ F-09를 API 단위로 구체화한 문서입니다.
> **TBD 항목은 구현하면서 결정하고 이 문서에 기록합니다.** 테이블은 `erd.md`를 기준으로 합니다.
> 가상 데이터·로컬 환경 기준입니다.

## 0. 공통

| 항목 | 내용 |
|---|---|
| 앱 | core-api `:8081`(계정계), channel-api `:8080`(채널계, MVP 이후) |
| 형식 | JSON, UTF-8. 금액은 원 단위 정수(long) |
| 문서 | Swagger UI `/swagger-ui.html` |
| 멱등키 | 헤더 `Idempotency-Key`(최대 64자). 이체만 필수. 입출금은 멱등성 미적용(설계 D2, 한계로 기록) |
| 추적 | 헤더 `X-Trace-Id`(channel-api가 생성하고 core-api로 전달, MVP 이후) |
| 응답 형식 | 모든 응답을 `ApiResponse`(core-api `common.response`)로 감싼다. 성공 `{ "success": true, "code": "CUSTOMER_CREATED", "message": "...", "data": {...} }`, 실패 `{ "success": false, "code": "INSUFFICIENT_BALANCE", "message": "...", "data": null }`. **HTTP 상태코드와 `code`는 같은 enum에서 나온다**(성공 `SuccessCode`, 실패 `ErrorCode`). 아래 기능 상세의 응답 예시는 `data` 부분이다 |
| 오류 코드 | `ErrorCode` enum, 예외 → 실패 응답 변환은 `GlobalExceptionHandler`(core-api `common.error`) |

### 성공 코드
| HTTP | code | 상황 |
|---|---|---|
| 200 | OK | 일반 조회·처리 성공 |
| 200 | DEPOSIT_COMPLETED | 입금(F-03) |
| 200 | WITHDRAW_COMPLETED | 출금(F-04) |
| 200 | TRANSFER_REPLAYED | 같은 멱등키 재전송, 기존 결과 반환(F-05) |
| 201 | CUSTOMER_CREATED | 고객 등록(F-01) |
| 201 | ACCOUNT_OPENED | 계좌 개설(F-02) |
| 201 | TRANSFER_COMPLETED | 이체 첫 처리 완료(F-05) |

### 공통 오류 코드 (초안)
| HTTP | code | 상황 |
|---|---|---|
| 400 | INVALID_REQUEST | 필수값 누락, 금액 ≤ 0, 형식 오류, `Idempotency-Key` 헤더 누락 |
| 404 | NOT_FOUND | 없는 URL |
| 405 | METHOD_NOT_ALLOWED | 지원하지 않는 HTTP 메서드 |
| 500 | INTERNAL_ERROR | 예상하지 못한 오류(상세는 서버 로그에만) |
| 404 | CUSTOMER_NOT_FOUND / ACCOUNT_NOT_FOUND / TRANSFER_NOT_FOUND | 대상 없음 |
| 409 | IDEMPOTENCY_KEY_CONFLICT | 같은 멱등키 + 다른 요청 본문 |
| 409 | OPTIMISTIC_LOCK_FAILED | 낙관적 락 재시도 초과(실험 ①) |
| 409 | LOCK_CONFLICT | 데드락 등 DB 잠금 충돌로 롤백됨, 같은 키로 재시도 가능(실험 ①) |
| 422 | INSUFFICIENT_BALANCE | 잔액 부족 |
| 422 | SAME_ACCOUNT | 출금 계좌 = 입금 계좌 |
| 422 | ACCOUNT_CLOSED | 해지 계좌 |

## 1. 기능 목록

| ID | 기능 | API | 앱 | 단계 | 관련 실험 |
|---|---|---|---|---|---|
| F-01 | 고객 등록 | `POST /customers` | core | MVP | |
| F-02 | 계좌 개설 / 조회 | `POST /accounts`, `GET /accounts/{accountId}` | core | MVP | |
| F-03 | 입금 | `POST /accounts/{accountId}/deposits` | core | MVP | |
| F-04 | 출금 | `POST /accounts/{accountId}/withdrawals` | core | MVP | ① |
| F-05 | 이체 | `POST /transfers` | core | MVP | ① ② |
| F-06 | 거래내역 조회 | `GET /accounts/{accountId}/transactions` | core | MVP | ④ |
| F-07 | 일 대사·정산 | 배치 `settlementJob(settleDate)` | core | 실험 ③ | ③ |
| F-08 | 채널 이체 중계 | `POST /channel/transfers` | channel | MVP 이후 | ② ⑥ |
| F-09 | 이체 상태 조회 | `GET /transfers/{idempotencyKey}` | core | MVP | ② ⑥ |

## 2. 기능 상세

### F-01 고객 등록
- **요청:** `POST /customers` `{ "name": "홍길동" }`
- **처리:** `customer`에 INSERT
- **응답:** `201` `{ "customerId": 1, "name": "홍길동" }`
- **예외:** name 누락·50자 초과 → 400

### F-02 계좌 개설 / 조회
- **요청:** `POST /accounts` `{ "customerId": 1 }`
- **처리:**
  1. 고객 존재 확인
  2. 계좌번호 생성: `nextval('account_no_seq')` → `110-NNN-NNNNNN`(설계 D7)
  3. `account`에 INSERT(잔액 0, ACTIVE)
- **응답:** `201` `{ "accountId": 10, "accountNo": "...", "balance": 0, "status": "ACTIVE" }`
- **조회:** `GET /accounts/{accountId}` → 위와 같은 형식
- **예외:** 고객 없음 → 404

### F-03 입금
- **요청:** `POST /accounts/{accountId}/deposits` `{ "amount": 10000 }`
- **처리(한 트랜잭션):**
  1. 계좌 조회, ACTIVE 확인
  2. 고객 계좌 잔액 +amount, 시스템 계좌 잔액 −amount(단일 시스템 계좌, 설계 D1)
  3. 원장 2건: 고객 CREDIT / 시스템 DEBIT, 같은 `tx_id`, 각 `balance_after`(설계 D4)
- **응답:** `200` `{ "accountId": 10, "balance": 1010000, "txId": "..." }`
- **예외:** 400(금액 ≤ 0), 404, 422 ACCOUNT_CLOSED

### F-04 출금
- **요청:** `POST /accounts/{accountId}/withdrawals` `{ "amount": 10000 }`
- **처리(한 트랜잭션):**
  1. 계좌 조회, ACTIVE 확인, 잔액 ≥ amount 확인
  2. 고객 계좌 잔액 −amount, 시스템 계좌 잔액 +amount
  3. 원장 2건: 고객 DEBIT / 시스템 CREDIT, 각 `balance_after`
- **응답:** F-03과 같은 형식
- **예외:** 400, 404, 422 INSUFFICIENT_BALANCE / ACCOUNT_CLOSED
- **주의:** 잔액 확인과 차감 사이의 경쟁 조건이 실험 ①의 대상입니다.

### F-05 이체
- **요청:** `POST /transfers`, 헤더 `Idempotency-Key: <키>`
  ```json
  { "fromAccountId": 10, "toAccountId": 20, "amount": 50000 }
  ```
- **처리:**
  1. 멱등키 확인
     - 처음 보는 키 → 진행
     - 같은 키 + 같은 본문, COMPLETED/FAILED → 기존 결과 그대로 반환
     - 같은 키 + 다른 본문(`request_hash` 불일치) → 409 IDEMPOTENCY_KEY_CONFLICT
     - 같은 키가 동시에 처리 중 → 앞 요청이 커밋될 때까지 대기한 뒤 위 규칙대로 응답(설계 D3, 열린 질문 1 결정)
  2. 검증: 같은 계좌 아님, 두 계좌 ACTIVE, 출금 계좌 잔액 ≥ amount
  3. 출금 계좌 −amount, 입금 계좌 +amount(락 방식은 실험 ① 비교 대상, 계좌 ID 순으로 락)
  4. 원장 2건: 출금 DEBIT / 입금 CREDIT, `transfer_id` 연결, 각 `balance_after`
  5. `transfer.status` = COMPLETED, `completed_at` 기록
  - 1~5는 한 트랜잭션(설계 D3). 업무 실패(잔액 부족·해지)는 `FAILED` + `fail_reason`으로 커밋하고, 같은 키 재요청에는 같은 실패를 반환
  - 구현 참고: `erd.md` 5절 "D3 구현 시 참고"
- **응답:** `201`(첫 처리) / `200`(재전송) `{ "transferId": 1, "idempotencyKey": "...", "status": "COMPLETED" }`
- **예외:** 400(키 누락 등), 404, 409, 422 INSUFFICIENT_BALANCE / SAME_ACCOUNT / ACCOUNT_CLOSED
- **금융 SI 대응:** 멱등키 = 거래고유번호

### F-06 거래내역 조회
- **요청:** `GET /accounts/{accountId}/transactions?from=2026-11-01&to=2026-11-30&size=20&cursor=...`
- **처리:** `ledger_entry`에서 해당 계좌 분개를 최신순으로 조회
- **응답:** `200`
  ```json
  { "items": [ { "txId": "...", "txType": "TRANSFER", "entryType": "DEBIT", "amount": 50000, "balanceAfter": 950000, "txDate": "2026-11-27", "createdAt": "..." } ],
    "nextCursor": 1234 }
  ```
- 기간 필터는 `tx_date` 기준. 거래 후 잔액(`balanceAfter`) 포함(설계 D4)
- **정렬·커서(열린 질문 3 결정):** 원장 `id` 내림차순. `nextCursor` = 마지막 항목 `id`(숫자), 없으면 `null`. `size` 기본 20, 최대 100. `from`·`to`는 선택
- **실험 ④:** OFFSET 방식 대비 커서 방식, 인덱스 유무 비교

### F-07 일 대사·정산 (배치)
- **실행:** Spring Batch `settlementJob`, 파라미터 `settleDate`(수동 실행 API 여부는 TBD)
- **처리:**
  1. 해당 거래일자(`tx_date`) 원장을 `tx_id` 단위로 묶어 차변 합과 대변 합 비교(chunk 단위)
  2. 불일치 거래 수 집계
  3. `settlement`에 결과 저장(일자별 1건)
- **재시작:** 중단 지점부터 재개, 같은 일자 결과 중복 없음
- **실험 ③:** 거래 100만 건, 오류 150건 주입, chunk 100/1,000/10,000 비교

### F-08 채널 이체 중계 (channel-api, MVP 이후)
- **요청:** `POST /channel/transfers`, 헤더 `X-Customer-Id`(간이 인증), 본문은 F-05와 같음
- **처리:**
  1. 출금 계좌가 요청 고객 소유인지 확인
  2. 멱등키 생성, `X-Trace-Id` 생성
  3. core-api `POST /transfers` 호출(타임아웃 설정)
  4. 타임아웃·연결 오류 시 F-09로 결과 확인 → 없으면 같은 멱등키로 재시도(최대 횟수 TBD)
- **응답:** core-api 결과를 전달. 결과를 끝내 모르면 `202` + 상태 확인 안내(TBD)
- **실험 ⑥:** 타임아웃 없음 / 타임아웃만 / 타임아웃 + 서킷브레이커
- **금융 SI 대응:** 원거래 조회, 망취소, MCI 경유 거래

### F-09 이체 상태 조회
- **요청:** `GET /transfers/{idempotencyKey}`
- **응답:** `200` `{ "transferId": 1, "status": "COMPLETED", "amount": 50000, "failReason": null }`
- **예외:** 404 TRANSFER_NOT_FOUND(요청이 도달하지 않았음 → 재시도 가능)
- **금융 SI 대응:** 원거래 조회

## 3. TBD 목록

설계 D1~D7로 결정된 항목(입출금 멱등성, 같은 키 처리 중 응답, 거래 후 잔액, 계좌번호 형식)은 목록에서 제외했습니다.
| 항목 | 관련 |
|---|---|
| 낙관적 락 재시도 횟수·간격 | 열린 질문 2 |
| 정산 수동 실행 API 여부 | F-07 |
| 채널 재시도 횟수, 결과 불명 시 응답 | F-08 |
