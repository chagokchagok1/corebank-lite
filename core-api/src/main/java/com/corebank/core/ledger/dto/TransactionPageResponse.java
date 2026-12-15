package com.corebank.core.ledger.dto;

import java.util.List;

/** nextCursor 가 null 이면 마지막 페이지. 다음 페이지는 ?cursor={nextCursor} 로 요청한다. */
public record TransactionPageResponse(List<TransactionItem> items, Long nextCursor) {
}
