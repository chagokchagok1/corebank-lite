package com.corebank.core.account.dto;

/** 입금·출금 결과. txId 로 원장 분개 2건을 찾을 수 있다. */
public record BalanceResponse(long accountId, long balance, String txId) {
}
