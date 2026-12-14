package com.corebank.core.account.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record OpenAccountRequest(
        @NotNull @Positive Long customerId
) {
}
