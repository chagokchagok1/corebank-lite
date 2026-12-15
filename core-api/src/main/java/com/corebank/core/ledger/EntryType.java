package com.corebank.core.ledger;

/** 계좌 기준: CREDIT = 잔액 증가, DEBIT = 잔액 감소 (시스템 계좌도 같은 규칙) */
public enum EntryType {
    DEBIT, CREDIT
}
