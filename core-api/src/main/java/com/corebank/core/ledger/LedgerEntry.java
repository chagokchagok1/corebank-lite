package com.corebank.core.ledger;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * ledger_entry 한 행(분개). 한 거래(txId)의 DEBIT 합 = CREDIT 합 이어야 한다(불변식 I3).
 * tx_date·created_at 은 DB 기본값을 쓴다.
 */
public class LedgerEntry {

    private Long id;
    private String txId;
    private long accountId;
    private EntryType entryType;
    private long amount;
    private long balanceAfter;
    private TxType txType;
    private Long transferId;
    private LocalDate txDate;
    private OffsetDateTime createdAt;

    private LedgerEntry() {
    }

    /** 입출금 분개. balanceAfter = 이 분개 반영 직후 잔액(설계 D4). */
    public static LedgerEntry of(String txId, long accountId, EntryType entryType,
                                 long amount, long balanceAfter, TxType txType) {
        LedgerEntry entry = new LedgerEntry();
        entry.txId = txId;
        entry.accountId = accountId;
        entry.entryType = entryType;
        entry.amount = amount;
        entry.balanceAfter = balanceAfter;
        entry.txType = txType;
        return entry;
    }

    /** 이체 분개. transfer_id 로 이체 1건과 연결된다(불변식 I5). */
    public static LedgerEntry ofTransfer(String txId, long accountId, EntryType entryType,
                                         long amount, long balanceAfter, long transferId) {
        LedgerEntry entry = of(txId, accountId, entryType, amount, balanceAfter, TxType.TRANSFER);
        entry.transferId = transferId;
        return entry;
    }

    public Long getId() {
        return id;
    }

    public String getTxId() {
        return txId;
    }

    public long getAccountId() {
        return accountId;
    }

    public EntryType getEntryType() {
        return entryType;
    }

    public long getAmount() {
        return amount;
    }

    public long getBalanceAfter() {
        return balanceAfter;
    }

    public TxType getTxType() {
        return txType;
    }

    public Long getTransferId() {
        return transferId;
    }

    public LocalDate getTxDate() {
        return txDate;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
