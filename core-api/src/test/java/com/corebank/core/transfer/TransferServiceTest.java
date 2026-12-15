package com.corebank.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.corebank.core.account.AccountService;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.customer.CustomerService;

/** F-05 이체, F-09 상태 조회 통합 테스트. 각 테스트는 롤백된다. 동시 요청은 커밋이 필요해 HTTP 로 따로 확인한다. */
@SpringBootTest
@Transactional
class TransferServiceTest {

    @Autowired
    CustomerService customerService;

    @Autowired
    AccountService accountService;

    @Autowired
    TransferService transferService;

    @Autowired
    JdbcTemplate jdbc;

    long from;
    long to;
    String key;

    @BeforeEach
    void setUp() {
        long customerId = customerService.register("이체테스트").customerId();
        from = accountService.open(customerId).accountId();
        to = accountService.open(customerId).accountId();
        accountService.deposit(from, 10_000);
        key = UUID.randomUUID().toString();
    }

    @Test
    void 이체하면_잔액이_옮겨지고_원장_2건이_이체에_연결된다() {
        TransferResult result = transferService.transfer(key, from, to, 3_000);

        assertThat(result.replayed()).isFalse();
        assertThat(result.response().status()).isEqualTo("COMPLETED");
        assertThat(balance(from)).isEqualTo(7_000);
        assertThat(balance(to)).isEqualTo(3_000);

        List<Map<String, Object>> entries = jdbc.queryForList(
                "SELECT account_id, entry_type, balance_after FROM ledger_entry WHERE transfer_id = ? ORDER BY entry_type",
                result.response().transferId());
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0)).containsEntry("entry_type", "CREDIT").containsEntry("account_id", to)
                .containsEntry("balance_after", 3_000L);
        assertThat(entries.get(1)).containsEntry("entry_type", "DEBIT").containsEntry("account_id", from)
                .containsEntry("balance_after", 7_000L);
        assertThat(jdbc.queryForObject("SELECT completed_at IS NOT NULL FROM transfer WHERE id = ?",
                Boolean.class, result.response().transferId())).isTrue();
    }

    @Test
    void 같은_키_같은_본문을_다시_보내면_기존_결과를_돌려주고_한_번만_이체된다() {
        TransferResult first = transferService.transfer(key, from, to, 3_000);
        TransferResult second = transferService.transfer(key, from, to, 3_000);

        assertThat(second.replayed()).isTrue();
        assertThat(second.response()).isEqualTo(first.response());
        assertThat(balance(from)).isEqualTo(7_000);
    }

    @Test
    void 같은_키_다른_본문이면_IDEMPOTENCY_KEY_CONFLICT() {
        transferService.transfer(key, from, to, 3_000);

        assertErrorCode(() -> transferService.transfer(key, from, to, 5_000), ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
    }

    @Test
    void 잔액_부족은_FAILED로_기록되고_재전송에도_같은_실패() {
        TransferResult first = transferService.transfer(key, from, to, 10_001);

        assertThat(first.response().status()).isEqualTo("FAILED");
        assertThat(first.response().failReason()).isEqualTo("INSUFFICIENT_BALANCE");
        assertThat(balance(from)).isEqualTo(10_000);
        assertThat(transferService.find(key).status()).isEqualTo("FAILED");

        TransferResult second = transferService.transfer(key, from, to, 10_001);
        assertThat(second.replayed()).isTrue();
        assertThat(second.response().failReason()).isEqualTo("INSUFFICIENT_BALANCE");
    }

    @Test
    void 해지_계좌로_이체하면_FAILED_ACCOUNT_CLOSED() {
        jdbc.update("UPDATE account SET status = 'CLOSED' WHERE id = ?", to);

        TransferResult result = transferService.transfer(key, from, to, 1_000);

        assertThat(result.response().failReason()).isEqualTo("ACCOUNT_CLOSED");
    }

    @Test
    void 같은_계좌_없는_계좌는_기록_없이_거절() {
        assertErrorCode(() -> transferService.transfer(key, from, from, 1_000), ErrorCode.SAME_ACCOUNT);
        assertErrorCode(() -> transferService.transfer(key, from, Long.MAX_VALUE, 1_000), ErrorCode.ACCOUNT_NOT_FOUND);
        assertErrorCode(() -> transferService.find(key), ErrorCode.TRANSFER_NOT_FOUND);
    }

    private long balance(long accountId) {
        return accountService.find(accountId).balance();
    }

    private void assertErrorCode(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
