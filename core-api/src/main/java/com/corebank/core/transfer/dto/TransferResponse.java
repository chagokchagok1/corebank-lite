package com.corebank.core.transfer.dto;

import com.corebank.core.transfer.Transfer;

/** 이체 처리(F-05)와 상태 조회(F-09) 공통 응답. */
public record TransferResponse(
        long transferId,
        String idempotencyKey,
        String status,
        long amount,
        String failReason
) {
    public static TransferResponse from(Transfer transfer) {
        return new TransferResponse(transfer.getId(), transfer.getIdempotencyKey(),
                transfer.getStatus(), transfer.getAmount(), transfer.getFailReason());
    }
}
