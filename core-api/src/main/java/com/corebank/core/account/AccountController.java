package com.corebank.core.account;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.corebank.core.account.dto.AccountResponse;
import com.corebank.core.account.dto.AmountRequest;
import com.corebank.core.account.dto.BalanceResponse;
import com.corebank.core.account.dto.OpenAccountRequest;
import com.corebank.core.common.response.ApiResponse;
import com.corebank.core.common.response.SuccessCode;

import jakarta.validation.Valid;

/** F-02 계좌 개설 / 조회, F-03 입금, F-04 출금 */
@RestController
@RequestMapping("/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<AccountResponse>> open(@Valid @RequestBody OpenAccountRequest request) {
        AccountResponse response = accountService.open(request.customerId());
        return ApiResponse.of(SuccessCode.ACCOUNT_OPENED, response);
    }

    @GetMapping("/{accountId}")
    public ResponseEntity<ApiResponse<AccountResponse>> find(@PathVariable long accountId) {
        return ApiResponse.of(SuccessCode.OK, accountService.find(accountId));
    }

    @PostMapping("/{accountId}/deposits")
    public ResponseEntity<ApiResponse<BalanceResponse>> deposit(@PathVariable long accountId,
                                                                @Valid @RequestBody AmountRequest request) {
        return ApiResponse.of(SuccessCode.DEPOSIT_COMPLETED, accountService.deposit(accountId, request.amount()));
    }

    @PostMapping("/{accountId}/withdrawals")
    public ResponseEntity<ApiResponse<BalanceResponse>> withdraw(@PathVariable long accountId,
                                                                 @Valid @RequestBody AmountRequest request) {
        return ApiResponse.of(SuccessCode.WITHDRAW_COMPLETED, accountService.withdraw(accountId, request.amount()));
    }
}
