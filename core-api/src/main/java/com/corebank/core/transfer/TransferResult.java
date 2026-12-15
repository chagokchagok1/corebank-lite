package com.corebank.core.transfer;

import com.corebank.core.transfer.dto.TransferResponse;

/**
 * 서비스 → 컨트롤러 전달용. replayed = 같은 멱등키의 재전송이라 기존 결과를 돌려준 경우(201 대신 200).
 */
public record TransferResult(TransferResponse response, boolean replayed) {
}
