package com.corebank.core.customer;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.corebank.core.customer.dto.CustomerResponse;

@Service
public class CustomerService {

    private final CustomerMapper customerMapper;

    public CustomerService(CustomerMapper customerMapper) {
        this.customerMapper = customerMapper;
    }

    @Transactional
    public CustomerResponse register(String name) {
        Customer customer = Customer.create(name);
        customerMapper.insert(customer);
        return CustomerResponse.from(customer);
    }
}
