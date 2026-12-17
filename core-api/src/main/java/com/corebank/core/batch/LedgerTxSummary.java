package com.corebank.core.batch;

/** 원장 대사 입력: 거래(tx_id) 1건의 분개 합계. ledger_entry 를 tx_id 로 묶은 결과. */
public record LedgerTxSummary(String txId, long debitSum, long creditSum, int entryCount) {
}
