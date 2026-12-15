package com.corebank.core.account.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 입금·출금 공통 요청. 금액은 원 단위 정수. */
public record AmountRequest(
        @NotNull @Positive Long amount
) {
}
