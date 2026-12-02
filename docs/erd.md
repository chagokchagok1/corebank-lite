# ERD · 테이블 정의서 (v0.2, 2026-11-27)

> `db/schema.sql` v0.2 기준입니다. 설계 결정 D1~D7과 사유는 5절에 있습니다.
> 가상 데이터·로컬 환경 기준입니다.

## 1. ERD

```mermaid
erDiagram
    customer ||--o{ account : "보유"
    account  ||--o{ ledger_entry : "분개"
    account  ||--o{ transfer : "출금 계좌(from)"
    account  ||--o{ transfer : "입금 계좌(to)"
    transfer |o--o{ ledger_entry : "이체 분개(2건)"
    account  ||--o| account_initial : "초기 잔액 스냅샷(실험용)"

    customer {
        BIGSERIAL id PK
        VARCHAR50 name
        TIMESTAMPTZ created_at
    }
    account {
        BIGSERIAL id PK
        BIGINT customer_id FK "시스템 계좌는 NULL"
        VARCHAR20 account_no UK "110-NNN-NNNNNN"
        BOOLEAN is_system "1개만 TRUE"
        BIGINT balance "CHECK 없음(실험 ①)"
        BIGINT version "낙관적 락"
        VARCHAR10 status "ACTIVE/CLOSED"
        TIMESTAMPTZ created_at
    }
    transfer {
        BIGSERIAL id PK
        VARCHAR64 idempotency_key UK
        VARCHAR64 request_hash
        BIGINT from_account_id FK
        BIGINT to_account_id FK
        BIGINT amount "> 0"
        VARCHAR12 status "COMPLETED/FAILED"
        VARCHAR100 fail_reason "FAILED일 때만"
        TIMESTAMPTZ created_at
        TIMESTAMPTZ completed_at
    }
    ledger_entry {
        BIGSERIAL id PK
        VARCHAR36 tx_id "같은 거래 묶음(UUID)"
        BIGINT account_id FK
        VARCHAR6 entry_type "DEBIT/CREDIT"
        BIGINT amount "> 0"
        BIGINT balance_after "거래 후 잔액"
        VARCHAR10 tx_type "DEPOSIT/WITHDRAW/TRANSFER"
        BIGINT transfer_id FK "이체일 때만"
        DATE tx_date "거래일자(KST)"
        TIMESTAMPTZ created_at
    }
    settlement {
        BIGSERIAL id PK
        DATE settle_date UK
        BIGINT total_tx_count
        BIGINT debit_sum
        BIGINT credit_sum
        BIGINT mismatch_count
        VARCHAR12 status "COMPLETED/FAILED"
        TIMESTAMPTZ created_at
    }
    account_initial {
        BIGINT account_id PK,FK
        BIGINT initial_balance
    }
```

- `settlement`는 다른 테이블과 FK가 없는 집계 결과 테이블입니다.
- `account_initial`은 불변식 검증용 스냅샷입니다(업무 테이블 아님). `scripts/seed.sql`이 채웁니다.
- 시퀀스 `account_no_seq`: 고객 계좌번호 일련번호.

## 2. 테이블 정의서

DB 타임존은 `Asia/Seoul`입니다(`ALTER DATABASE ... SET timezone`).

### customer (고객)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 고객 ID |
| name | VARCHAR(50) | NOT NULL | 고객명 |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | 등록 일시 |

### account (계좌)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 계좌 ID |
| customer_id | BIGINT | FK → customer.id | 소유 고객. 시스템 계좌는 NULL |
| account_no | VARCHAR(20) | NOT NULL, UNIQUE, 형식 CHECK | `110-NNN-NNNNNN`, 시스템 계좌 `999-000-000001` |
| is_system | BOOLEAN | NOT NULL, DEFAULT FALSE | 입출금 상대편(현금) 계좌 여부 |
| balance | BIGINT | NOT NULL, DEFAULT 0 | 잔액(원). **`CHECK (balance >= 0)` 의도적 미적용**(실험 ①) |
| version | BIGINT | NOT NULL, DEFAULT 0 | 낙관적 락 버전 |
| status | VARCHAR(10) | NOT NULL, DEFAULT 'ACTIVE', CHECK | ACTIVE / CLOSED |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | 개설 일시 |

| 제약·인덱스 | 내용 |
|---|---|
| ck_account_status | status ∈ (ACTIVE, CLOSED) |
| ck_account_no_fmt | `^[0-9]{3}-[0-9]{3}-[0-9]{6}$` |
| ck_account_owner | 시스템 계좌 ⇔ customer_id NULL |
| ux_account_single_system | 시스템 계좌는 1개만(부분 UNIQUE 인덱스) |

### transfer (이체 요청)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 이체 ID |
| idempotency_key | VARCHAR(64) | NOT NULL, UNIQUE | 멱등키(헤더 `Idempotency-Key`). 금융 SI의 거래고유번호 |
| request_hash | VARCHAR(64) | NOT NULL | 요청 본문 해시. 같은 키 + 다른 본문 감지 |
| from_account_id | BIGINT | NOT NULL, FK → account.id | 출금 계좌 |
| to_account_id | BIGINT | NOT NULL, FK → account.id | 입금 계좌 |
| amount | BIGINT | NOT NULL, CHECK > 0 | 이체 금액(원) |
| status | VARCHAR(12) | NOT NULL, CHECK | COMPLETED / FAILED (IN_PROGRESS는 비교 실험용 예약값) |
| fail_reason | VARCHAR(100) | FAILED일 때만 NOT NULL | 실패 사유 코드 |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | 요청 일시 |
| completed_at | TIMESTAMPTZ | | 완료 일시 |

| 제약 | 내용 |
|---|---|
| ck_transfer_amount | amount > 0 |
| ck_transfer_accounts | from ≠ to |
| ck_transfer_status | status ∈ (IN_PROGRESS, COMPLETED, FAILED) |
| ck_transfer_fail | status = FAILED ⇔ fail_reason 있음 |

### ledger_entry (원장 분개, 복식부기)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 분개 ID(계좌별 기록 순서) |
| tx_id | VARCHAR(36) | NOT NULL | 같은 거래의 분개 묶음 ID(UUID 문자열) |
| account_id | BIGINT | NOT NULL, FK → account.id | 대상 계좌 |
| entry_type | VARCHAR(6) | NOT NULL, CHECK | CREDIT = 증가, DEBIT = 감소 |
| amount | BIGINT | NOT NULL, CHECK > 0 | 금액(원) |
| balance_after | BIGINT | NOT NULL | 이 분개 반영 직후 계좌 잔액 |
| tx_type | VARCHAR(10) | NOT NULL, CHECK | DEPOSIT / WITHDRAW / TRANSFER |
| transfer_id | BIGINT | FK → transfer.id | TRANSFER일 때만(CHECK) |
| tx_date | DATE | NOT NULL, DEFAULT 오늘(KST) | 거래일자. 정산 배치 기준 |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | 기록 일시 |

인덱스: PK 외 없음. **조회 인덱스는 실험 ④ 전까지 의도적으로 만들지 않습니다.**

분개 규칙:
| 거래 | 고객(출금) 계좌 | 상대편 |
|---|---|---|
| 입금 | 고객 CREDIT | 시스템 DEBIT |
| 출금 | 고객 DEBIT | 시스템 CREDIT |
| 이체 | 출금 계좌 DEBIT | 입금 계좌 CREDIT |

### settlement (일 대사 결과)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | |
| settle_date | DATE | NOT NULL, UNIQUE | 정산 대상 거래일자 |
| total_tx_count | BIGINT | NOT NULL | 대상 거래 수 |
| debit_sum | BIGINT | NOT NULL | 차변 합계 |
| credit_sum | BIGINT | NOT NULL | 대변 합계 |
| mismatch_count | BIGINT | NOT NULL | 차변 ≠ 대변 거래 수 |
| status | VARCHAR(12) | NOT NULL, CHECK | COMPLETED / FAILED |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |

Spring Batch 메타 테이블(`BATCH_*`)은 실험 ③에서 추가합니다.

### account_initial (실험용 스냅샷)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| account_id | BIGINT | PK, FK → account.id | 계좌 ID |
| initial_balance | BIGINT | NOT NULL | seed 직후 잔액 |

## 3. 초기 데이터 (`scripts/seed.sql`)
| 항목 | 값 |
|---|---|
| 시스템 계좌 | 1개, id 1, `999-000-000001`, 잔액 0 |
| 고객 | 1,000명(`고객0001` ~ `고객1000`) |
| 고객 계좌 | 2,000개, 고객 n의 계좌 id = 2n, 2n+1, `110-000-000001` ~ `110-000-002000` |
| 초기 잔액 | 고객 계좌당 1,000,000원(합계 2,000,000,000원), 원장 없이 직접 적재 |
| 스냅샷 | 적재 직후 전 계좌를 `account_initial`에 저장 |

## 4. 불변식 (`db/invariants.sql`, 실행: `scripts/check.sh`)
| ID | 위반 조건 | 잡아내는 문제 |
|---|---|---|
| I1 | 전체 잔액 합계 − 초기 합계 ≠ 0 | 돈이 생기거나 사라짐(lost update 등) |
| I2 | 잔액 < 0 인 고객 계좌 | 잔액 확인과 차감 사이 경쟁 조건 |
| I3 | 차변 합 ≠ 대변 합 인 거래 | 한쪽 분개만 기록 |
| I4 | 잔액 ≠ 초기 잔액 + 원장 순합계 인 계좌(신규 계좌 포함) | 원장 없이 잔액만 바뀜 |
| I5 | COMPLETED 인데 분개가 정확히 2건(출금 DEBIT·입금 CREDIT, 금액 일치)이 아님, 또는 미완료인데 분개 있음 | 이체와 원장 불일치 |
| I6 | 커밋된 IN_PROGRESS 이체 | D3 위반(처리 중 상태가 남음) |
| I7 | 마지막 분개의 balance_after ≠ 현재 잔액 | 거래 후 잔액 오기록 |

검증(2026-11-27): seed 직후 전부 0. 정상 거래(입금·이체 성공·이체 실패·신규 계좌 입금) 후 전부 0.
일부러 깬 데이터는 각각 해당 규칙만 검출(B1 → I1·I4, B2 → I2, B3 → I1·I3, B5 → I5, B6 → I6, B7 → I7).

## 5. 설계 결정 (D1~D7)

| # | 항목 | 결정 | 사유 | 감수하는 점 / 나중에 바꿀 조건 |
|---|---|---|---|---|
| D1 | 시스템 계좌 | **단일 행 유지**(부분 UNIQUE 인덱스로 1개 강제) | 실험 ① 대상은 고객↔고객 이체라 영향 없음. 구조가 단순하고 복식부기 상대편이 명확 | 입출금 동시 부하 시 이 행이 경합 지점. 필요하면 실험 ①에서 관찰 항목으로 추가하거나 분산(여러 시스템 계좌)으로 확장 |
| D2 | 거래 헤더 테이블 | **두지 않음.** 이체만 `transfer`, 원장은 `tx_id`로 묶음 | MVP 일정. 멱등성이 필요한 건 이체(채널이 재시도하는 대상) | 입출금은 멱등성 없음(한계로 기록). 입출금도 채널 재시도 대상이 되면 헤더 테이블 도입 |
| D3 | 이체 상태 커밋 시점 | **한 트랜잭션.** 커밋된 상태는 COMPLETED / FAILED만 | 가장 단순하고 정합성 판단이 명확. PG는 같은 키 동시 INSERT를 UNIQUE 인덱스에서 대기시키므로 "처리 중" 응답이 필요 없음 | IN_PROGRESS는 "선기록 후 처리" 비교용 예약값. 커밋되면 I6 위반 |
| D4 | 거래 후 잔액 | **`balance_after` 저장** | 금융 거래내역의 기본 항목. 조회 시 재계산 불필요. 동시성 오류를 I7로 한 번 더 검출 | 쓰기 시 갱신된 잔액을 받아야 함(`UPDATE ... RETURNING balance`) |
| D5 | 시각·거래일자 | **TIMESTAMPTZ + `tx_date DATE`(KST)**, DB 타임존 Asia/Seoul | 정산은 거래일자 단위. 타임존 없는 TIMESTAMP는 경계가 모호. 금융 SI의 거래일자 컬럼과 같은 개념 | 실험 ③ 데이터 생성 시 tx_date를 직접 지정할 수 있음 |
| D6 | `account_initial` 위치 | **`schema.sql`에 정의**, seed가 채움 | reset 시 TRUNCATE만으로 초기화 가능. FK로 잘못된 계좌 ID 방지 | – |
| D7 | 번호 형식 | **계좌번호 `110-NNN-NNNNNN`(시퀀스), 시스템 `999-000-000001`. 고객번호는 도입 안 함** | 은행 계좌번호처럼 보이되 생성 규칙이 단순. 형식은 CHECK로 강제 | 고객번호가 필요해지면 컬럼 추가 |

### D3 구현 시 참고(이체 흐름)
1. `transfer` INSERT(키 선점). 같은 키가 동시에 오면 두 번째 요청은 첫 요청 커밋까지 대기한 뒤 키 중복이 됩니다.
   - 키 중복이면 기존 행을 조회해 `request_hash` 비교 → 같으면 기존 결과 반환, 다르면 409.
   - PG는 오류가 난 트랜잭션 안에서 더 이상 쿼리를 못 합니다. 중복 예외를 잡은 뒤 같은 트랜잭션에서 조회하면 실패하니, `INSERT ... ON CONFLICT DO NOTHING RETURNING id` 방식과 비교해 보세요.
2. 계좌를 ID 작은 순서로 잠그고 검증(해지·잔액).
   - 업무 실패면 `status = FAILED`, `fail_reason` 기록 후 커밋. 같은 키 재요청에는 같은 FAILED를 돌려줍니다(재시도하려면 새 키).
3. 잔액 변경(`RETURNING balance`) → 원장 2건(`balance_after`) → `COMPLETED`, `completed_at`.
