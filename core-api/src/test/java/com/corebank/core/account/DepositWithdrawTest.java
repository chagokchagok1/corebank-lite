package com.corebank.core.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.corebank.core.account.dto.BalanceResponse;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.customer.CustomerService;

/** F-03 입금, F-04 출금 통합 테스트. 시스템 계좌가 시드되어 있어야 한다. 각 테스트는 롤백된다. */
@SpringBootTest
@Transactional
class DepositWithdrawTest {

    @Autowired
    CustomerService customerService;

    @Autowired
    AccountService accountService;

    @Autowired
    JdbcTemplate jdbc;

    long accountId;

    @BeforeEach
    void setUp() {
        long customerId = customerService.register("입출금테스트").customerId();
        accountId = accountService.open(customerId).accountId();
    }

    @Test
    void 입금하면_잔액이_늘고_원장_2건이_차대변_일치() {
        long systemBefore = systemBalance();

        BalanceResponse result = accountService.deposit(accountId, 10_000);

        assertThat(result.balance()).isEqualTo(10_000);
        assertThat(accountService.find(accountId).balance()).isEqualTo(10_000);
        assertThat(systemBalance()).isEqualTo(systemBefore - 10_000);

        List<Map<String, Object>> entries = entries(result.txId());
        assertThat(entries).hasSize(2);
        assertThat(entries).anySatisfy(e -> {
            assertThat(e.get("account_id")).isEqualTo(accountId);
            assertThat(e.get("entry_type")).isEqualTo("CREDIT");
            assertThat(e.get("balance_after")).isEqualTo(10_000L);
            assertThat(e.get("tx_type")).isEqualTo("DEPOSIT");
        });
        assertThat(entries).anySatisfy(e -> {
            assertThat(e.get("entry_type")).isEqualTo("DEBIT");
            assertThat(e.get("balance_after")).isEqualTo(systemBefore - 10_000);
        });
    }

    @Test
    void 출금하면_잔액이_줄고_원장은_고객_DEBIT() {
        accountService.deposit(accountId, 10_000);

        BalanceResponse result = accountService.withdraw(accountId, 3_000);

        assertThat(result.balance()).isEqualTo(7_000);
        assertThat(entries(result.txId())).anySatisfy(e -> {
            assertThat(e.get("account_id")).isEqualTo(accountId);
            assertThat(e.get("entry_type")).isEqualTo("DEBIT");
            assertThat(e.get("balance_after")).isEqualTo(7_000L);
            assertThat(e.get("tx_type")).isEqualTo("WITHDRAW");
        });
    }

    @Test
    void 잔액보다_많이_출금하면_INSUFFICIENT_BALANCE_잔액은_그대로() {
        accountService.deposit(accountId, 1_000);

        assertErrorCode(() -> accountService.withdraw(accountId, 1_001), ErrorCode.INSUFFICIENT_BALANCE);
        assertThat(accountService.find(accountId).balance()).isEqualTo(1_000);
    }

    @Test
    void 해지_계좌는_ACCOUNT_CLOSED() {
        jdbc.update("UPDATE account SET status = 'CLOSED' WHERE id = ?", accountId);

        assertErrorCode(() -> accountService.deposit(accountId, 1_000), ErrorCode.ACCOUNT_CLOSED);
        assertErrorCode(() -> accountService.withdraw(accountId, 1_000), ErrorCode.ACCOUNT_CLOSED);
    }

    @Test
    void 없는_계좌_또는_시스템_계좌는_ACCOUNT_NOT_FOUND() {
        long systemId = jdbc.queryForObject("SELECT id FROM account WHERE is_system", Long.class);

        assertErrorCode(() -> accountService.deposit(Long.MAX_VALUE, 1_000), ErrorCode.ACCOUNT_NOT_FOUND);
        assertErrorCode(() -> accountService.deposit(systemId, 1_000), ErrorCode.ACCOUNT_NOT_FOUND);
    }

    private long systemBalance() {
        return jdbc.queryForObject("SELECT balance FROM account WHERE is_system", Long.class);
    }

    private List<Map<String, Object>> entries(String txId) {
        return jdbc.queryForList(
                "SELECT account_id, entry_type, amount, balance_after, tx_type FROM ledger_entry WHERE tx_id = ?",
                txId);
    }

    private void assertErrorCode(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
