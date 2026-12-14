package com.corebank.core.customer;

import java.time.OffsetDateTime;

/**
 * customer 테이블 행. INSERT 시 useGeneratedKeys로 id를 채워 받아야 하므로 record가 아닌 클래스로 둔다.
 */
public class Customer {

    private Long id;
    private String name;
    private OffsetDateTime createdAt;

    private Customer() {
    }

    public static Customer create(String name) {
        Customer customer = new Customer();
        customer.name = name;
        return customer;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
