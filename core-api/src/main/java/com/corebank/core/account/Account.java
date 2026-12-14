package com.corebank.core.account;

import java.time.OffsetDateTime;

/**
 * account 테이블 행. INSERT 시 useGeneratedKeys로 id를 채워 받아야 하므로 record가 아닌 클래스로 둔다.
 */
public class Account {

    private Long id;
    private Long customerId;
    private String accountNo;
    private boolean system;
    private long balance;
    private long version;
    private String status;
    private OffsetDateTime createdAt;

    private Account() {
    }

    /** 신규 고객 계좌. balance·status·version 은 DB 기본값(0, ACTIVE, 0)을 쓴다. */
    public static Account open(long customerId, String accountNo) {
        Account account = new Account();
        account.customerId = customerId;
        account.accountNo = accountNo;
        return account;
    }

    public Long getId() {
        return id;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public String getAccountNo() {
        return accountNo;
    }

    public boolean isSystem() {
        return system;
    }

    public long getBalance() {
        return balance;
    }

    public long getVersion() {
        return version;
    }

    public String getStatus() {
        return status;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
