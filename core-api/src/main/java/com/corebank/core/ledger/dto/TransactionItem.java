package com.corebank.core.ledger.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import com.corebank.core.ledger.LedgerEntry;

/** 거래내역 한 줄. balanceAfter = 이 거래 직후 잔액(설계 D4). */
public record TransactionItem(
        String txId,
        String txType,
        String entryType,
        long amount,
        long balanceAfter,
        LocalDate txDate,
        OffsetDateTime createdAt
) {
    public static TransactionItem from(LedgerEntry entry) {
        return new TransactionItem(entry.getTxId(), entry.getTxType().name(), entry.getEntryType().name(),
                entry.getAmount(), entry.getBalanceAfter(), entry.getTxDate(), entry.getCreatedAt());
    }
}
