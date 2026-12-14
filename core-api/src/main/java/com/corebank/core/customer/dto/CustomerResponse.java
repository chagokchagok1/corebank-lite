package com.corebank.core.customer.dto;

import com.corebank.core.customer.Customer;

public record CustomerResponse(Long customerId, String name) {

    public static CustomerResponse from(Customer customer) {
        return new CustomerResponse(customer.getId(), customer.getName());
    }
}
