package com.corebank.core.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import com.corebank.core.account.dto.AccountResponse;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.customer.CustomerService;

/** 로컬 docker PostgreSQL 에 붙는 통합 테스트. 각 테스트는 롤백된다(시퀀스 값은 소모됨). */
@SpringBootTest
@Transactional
class AccountServiceTest {

    @Autowired
    CustomerService customerService;

    @Autowired
    AccountService accountService;

    @Test
    void 계좌_개설_후_조회() {
        long customerId = customerService.register("테스트고객").customerId();

        AccountResponse opened = accountService.open(customerId);

        assertThat(opened.accountNo()).matches("^110-[0-9]{3}-[0-9]{6}$");
        assertThat(opened.balance()).isZero();
        assertThat(opened.status()).isEqualTo("ACTIVE");
        assertThat(accountService.find(opened.accountId())).isEqualTo(opened);
    }

    @Test
    void 없는_고객이면_CUSTOMER_NOT_FOUND() {
        assertThatThrownBy(() -> accountService.open(Long.MAX_VALUE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.CUSTOMER_NOT_FOUND);
    }

    @Test
    void 없는_계좌면_ACCOUNT_NOT_FOUND() {
        assertThatThrownBy(() -> accountService.find(Long.MAX_VALUE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);
    }
}
