# ERD · 테이블 정의서 (초안 v0.1, 2026-11-26)

> 현재 `db/schema.sql` 기준입니다. **설계 미결 사항(맨 아래)이 확정되면 갱신합니다.**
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
        TIMESTAMP created_at
    }
    account {
        BIGSERIAL id PK
        BIGINT customer_id FK "시스템 계좌는 NULL"
        VARCHAR20 account_no UK
        BOOLEAN is_system
        BIGINT balance "CHECK 없음(실험 ①)"
        BIGINT version "낙관적 락"
        VARCHAR10 status "ACTIVE/CLOSED"
        TIMESTAMP created_at
    }
    transfer {
        BIGSERIAL id PK
        VARCHAR64 idempotency_key UK
        VARCHAR64 request_hash
        BIGINT from_account_id FK
        BIGINT to_account_id FK
        BIGINT amount "> 0"
        VARCHAR12 status "IN_PROGRESS/COMPLETED/FAILED"
        VARCHAR100 fail_reason
        TIMESTAMP created_at
        TIMESTAMP completed_at
    }
    ledger_entry {
        BIGSERIAL id PK
        VARCHAR36 tx_id "같은 거래 묶음"
        BIGINT account_id FK
        VARCHAR6 entry_type "DEBIT/CREDIT"
        BIGINT amount "> 0"
        VARCHAR10 tx_type "DEPOSIT/WITHDRAW/TRANSFER"
        BIGINT transfer_id FK "이체일 때만"
        TIMESTAMP created_at
    }
    settlement {
        BIGSERIAL id PK
        DATE settle_date UK
        BIGINT total_tx_count
        BIGINT debit_sum
        BIGINT credit_sum
        BIGINT mismatch_count
        VARCHAR12 status "COMPLETED/FAILED"
        TIMESTAMP created_at
    }
    account_initial {
        BIGINT account_id
        BIGINT initial_balance
    }
```

- `settlement`는 다른 테이블과 FK가 없는 집계 결과 테이블입니다.
- `account_initial`은 불변식 검증용 스냅샷입니다. 업무 테이블이 아니며, 현재 `schema.sql`에는 없고 seed 단계에서 만듭니다.

## 2. 테이블 정의서

### customer (고객)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 고객 ID |
| name | VARCHAR(50) | NOT NULL | 고객명 |
| created_at | TIMESTAMP | NOT NULL, DEFAULT now() | 등록 일시 |

### account (계좌)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 계좌 ID |
| customer_id | BIGINT | FK → customer.id, NULL 허용 | 소유 고객. 시스템 계좌는 NULL |
| account_no | VARCHAR(20) | NOT NULL, UNIQUE | 계좌번호 |
| is_system | BOOLEAN | NOT NULL, DEFAULT FALSE | 입출금 상대편(현금) 계좌 여부 |
| balance | BIGINT | NOT NULL, DEFAULT 0 | 잔액(원). **`CHECK (balance >= 0)` 의도적 미적용**(실험 ①) |
| version | BIGINT | NOT NULL, DEFAULT 0 | 낙관적 락 버전 |
| status | VARCHAR(10) | NOT NULL, DEFAULT 'ACTIVE' | ACTIVE / CLOSED |
| created_at | TIMESTAMP | NOT NULL, DEFAULT now() | 개설 일시 |

### transfer (이체 요청)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 이체 ID |
| idempotency_key | VARCHAR(64) | NOT NULL, UNIQUE | 멱등키(헤더 `Idempotency-Key`). 금융 SI의 거래고유번호에 해당 |
| request_hash | VARCHAR(64) | NOT NULL | 요청 본문 해시. 같은 키 + 다른 본문 감지 |
| from_account_id | BIGINT | NOT NULL, FK → account.id | 출금 계좌 |
| to_account_id | BIGINT | NOT NULL, FK → account.id | 입금 계좌 |
| amount | BIGINT | NOT NULL, CHECK > 0 | 이체 금액(원) |
| status | VARCHAR(12) | NOT NULL | IN_PROGRESS / COMPLETED / FAILED |
| fail_reason | VARCHAR(100) | | 실패 사유 |
| created_at | TIMESTAMP | NOT NULL, DEFAULT now() | 요청 일시 |
| completed_at | TIMESTAMP | | 완료 일시 |

테이블 제약: `CHECK (from_account_id <> to_account_id)`

### ledger_entry (원장 분개, 복식부기)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | BIGSERIAL | PK | 분개 ID |
| tx_id | VARCHAR(36) | NOT NULL | 같은 거래의 분개 묶음 ID |
| account_id | BIGINT | NOT NULL, FK → account.id | 대상 계좌 |
| entry_type | VARCHAR(6) | NOT NULL, CHECK IN ('DEBIT','CREDIT') | 고객 계좌 기준 CREDIT = 증가, DEBIT = 감소 |
| amount | BIGINT | NOT NULL, CHECK > 0 | 금액(원) |
| tx_type | VARCHAR(10) | NOT NULL | DEPOSIT / WITHDRAW / TRANSFER |
| transfer_id | BIGINT | FK → transfer.id | 이체 분개일 때만 |
| created_at | TIMESTAMP | NOT NULL, DEFAULT now() | 기록 일시 |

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
| settle_date | DATE | NOT NULL, UNIQUE | 정산 대상 일자 |
| total_tx_count | BIGINT | NOT NULL | 대상 거래 수 |
| debit_sum | BIGINT | NOT NULL | 차변 합계 |
| credit_sum | BIGINT | NOT NULL | 대변 합계 |
| mismatch_count | BIGINT | NOT NULL | 차변 ≠ 대변 거래 수 |
| status | VARCHAR(12) | NOT NULL | COMPLETED / FAILED |
| created_at | TIMESTAMP | NOT NULL, DEFAULT now() | |

Spring Batch 메타 테이블(`BATCH_*`)은 실험 ③에서 추가합니다.

### account_initial (실험용 스냅샷)
| 컬럼 | 타입 | 설명 |
|---|---|---|
| account_id | BIGINT | 계좌 ID |
| initial_balance | BIGINT | seed 직후 잔액 |

## 3. 불변식 (`db/invariants.sql`)
| ID | 내용 |
|---|---|
| I1 | 전체 잔액 합계(시스템 계좌 포함) = 초기 합계 |
| I2 | 고객 계좌 중 잔액 < 0 인 계좌 0개 |
| I3 | 차변 합 ≠ 대변 합 인 거래 0건 |
| I4 | 계좌 잔액 = 초기 잔액 + 원장 순합계 |

## 4. 설계 미결 사항 (사용자와 결정 후 반영)
| # | 항목 | 선택지 |
|---|---|---|
| D1 | 시스템 계좌 단일 행 병목 | 그대로 두고 실험 대상 / 잔액 미갱신(원장만) / 여러 개로 분산 |
| D2 | 거래 헤더 테이블 | 현 구조 유지 / `tx` 헤더(유형·멱등키·상태) + 원장 FK |
| D3 | 이체 IN_PROGRESS 커밋 시점 | 한 트랜잭션 / 선기록 후 처리 |
| D4 | 원장 거래 후 잔액 `balance_after` | 저장 / 미저장 |
| D5 | 거래일자 | `created_at`으로 자르기 / `tx_date DATE` 컬럼. TIMESTAMP vs TIMESTAMPTZ |
| D6 | `account_initial` 위치 | seed 스크립트 / `schema.sql` |
| D7 | 고객번호·계좌번호 형식 | 예: `110-xxx-xxxxxx` |
