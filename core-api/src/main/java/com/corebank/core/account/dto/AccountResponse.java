package com.corebank.core.account.dto;

import com.corebank.core.account.Account;

public record AccountResponse(Long accountId, String accountNo, long balance, String status) {

    public static AccountResponse from(Account account) {
        return new AccountResponse(account.getId(), account.getAccountNo(), account.getBalance(), account.getStatus());
    }
}
