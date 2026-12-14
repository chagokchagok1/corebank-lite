package com.corebank.core.customer;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.corebank.core.common.response.ApiResponse;
import com.corebank.core.common.response.SuccessCode;
import com.corebank.core.customer.dto.CreateCustomerRequest;
import com.corebank.core.customer.dto.CustomerResponse;

import jakarta.validation.Valid;

/** F-01 고객 등록 */
@RestController
@RequestMapping("/customers")
public class CustomerController {

    private final CustomerService customerService;

    public CustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<CustomerResponse>> register(@Valid @RequestBody CreateCustomerRequest request) {
        CustomerResponse response = customerService.register(request.name());
        return ApiResponse.of(SuccessCode.CUSTOMER_CREATED, response);
    }
}
