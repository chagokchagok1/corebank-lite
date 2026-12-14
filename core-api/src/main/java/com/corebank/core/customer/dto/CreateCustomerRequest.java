package com.corebank.core.customer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 50자 제한은 customer.name VARCHAR(50)과 맞춘다. */
public record CreateCustomerRequest(
        @NotBlank @Size(max = 50) String name
) {
}
