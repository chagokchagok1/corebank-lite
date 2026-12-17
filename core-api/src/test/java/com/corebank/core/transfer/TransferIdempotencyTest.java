package com.corebank.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.corebank.core.account.AccountService;
import com.corebank.core.customer.CustomerService;

/**
 * 실험 ② 멱등성 통합 테스트. 동시 요청은 각자 커밋해야 하므로 롤백하지 않는다.
 * 테스트용 고객·계좌가 로컬 DB 에 남는다(중복 이체도 차변 = 대변이라 불변식 I1~I7 은 지킨다).
 * 실험 전에는 scripts/reset.sh 로 초기화한다.
 *
 * 락 방식은 PESSIMISTIC 으로 고정해 "잔액 갱신 손실"이 아니라 "중복 처리"만 보이게 한다.
 */
class TransferIdempotencyTest {

    static final int RESENDS = 20;
    static final long INITIAL = 100_000;
    static final long AMOUNT = 1_000;

    abstract static class Base {

        @Autowired
        CustomerService customerService;

        @Autowired
        AccountService accountService;

        @Autowired
        TransferService transferService;

        @Autowired
        JdbcTemplate jdbc;

        @Autowired
        PlatformTransactionManager transactionManager;

        @Autowired
        DataSource dataSource;

        long from;
        long to;
        String key;

        final AtomicInteger created = new AtomicInteger();
        final AtomicInteger replayed = new AtomicInteger();
        final ConcurrentHashMap<String, AtomicInteger> errors = new ConcurrentHashMap<>();

        @BeforeEach
        void setUp() {
            long customerId = customerService.register("멱등성테스트").customerId();
            from = accountService.open(customerId).accountId();
            to = accountService.open(customerId).accountId();
            accountService.deposit(from, INITIAL);
            key = UUID.randomUUID().toString();
        }

        /**
         * 같은 키·같은 본문을 RESENDS 번 동시에 보낸다(응답 지연 중 재전송, 더블클릭 등).
         *
         * 그냥 동시에 보내면 첫 요청이 몇 ms 만에 커밋되어 경합이 거의 안 생긴다. 그래서 테스트가 출금 계좌 행을
         * 1초 동안 잠가 둔다. 첫 요청은 키를 INSERT 한 뒤 비관적 락에서 멈추고(커밋 전 = 처리 중),
         * 그동안 나머지 재전송이 도착한다. "처리가 느려 클라이언트가 재전송하는" 상황의 재현이다.
         */
        void resendConcurrently() throws Exception {
            try (Connection holder = dataSource.getConnection()) {
                holder.setAutoCommit(false);
                try (PreparedStatement ps = holder.prepareStatement("SELECT 1 FROM account WHERE id = ? FOR UPDATE")) {
                    ps.setLong(1, from);
                    ps.executeQuery();
                }
                List<Future<?>> futures = fire();
                Thread.sleep(1_000);
                holder.commit();   // 잠금 해제 → 첫 요청 커밋 → 대기하던 재전송이 결과를 받는다
                for (Future<?> f : futures) {
                    f.get(60, TimeUnit.SECONDS);
                }
            }
        }

        private List<Future<?>> fire() throws InterruptedException {
            ExecutorService pool = Executors.newFixedThreadPool(RESENDS);
            CountDownLatch ready = new CountDownLatch(RESENDS);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < RESENDS; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        record(transferService.transfer(key, from, to, AMOUNT));
                    } catch (DuplicateKeyException e) {
                        errors.computeIfAbsent("DUPLICATE_KEY", k -> new AtomicInteger()).incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            pool.shutdown();
            return futures;
        }

        void resendSequentially(int times) {
            for (int i = 0; i < times; i++) {
                record(transferService.transfer(key, from, to, AMOUNT));
            }
        }

        void record(TransferResult result) {
            (result.replayed() ? replayed : created).incrementAndGet();
        }

        int errors(String code) {
            AtomicInteger n = errors.get(code);
            return n == null ? 0 : n.get();
        }

        /** 이 계좌쌍에서 실제로 처리된 이체 건수. 클라이언트 입장에서 "이체 1건" 요청이었는지 확인한다. */
        int transferRows() {
            return jdbc.queryForObject(
                    "SELECT COUNT(*) FROM transfer WHERE from_account_id = ? AND status = 'COMPLETED'",
                    Integer.class, from);
        }

        long balance(long accountId) {
            return jdbc.queryForObject("SELECT balance FROM account WHERE id = ?", Long.class, accountId);
        }
    }

    @Nested
    @SpringBootTest(properties = {"corebank.transfer.lock-mode=PESSIMISTIC", "corebank.transfer.idempotency-mode=DB_UNIQUE"})
    class DB_UNIQUE extends Base {

        @Test
        void 같은_키를_동시에_보내도_이체는_1건이고_나머지는_기존_결과를_받는다() throws Exception {
            resendConcurrently();

            assertThat(transferRows()).isEqualTo(1);
            assertThat(created.get()).isEqualTo(1);
            assertThat(replayed.get()).isEqualTo(RESENDS - 1);
            assertThat(errors).isEmpty();
            assertThat(balance(from)).isEqualTo(INITIAL - AMOUNT);
        }

        /** 서버가 커밋 전에 죽은 경우(롤백). 키도 함께 롤백되므로 같은 키로 재시도하면 처음부터 1번 처리된다. */
        @Test
        void 처리_중_롤백되면_같은_키로_재시도해_1번만_처리된다() {
            TransactionTemplate outer = new TransactionTemplate(transactionManager);
            outer.executeWithoutResult(status -> {
                transferService.transfer(key, from, to, AMOUNT);
                status.setRollbackOnly();   // 커밋 직전 장애
            });
            assertThat(transferRows()).isZero();

            resendSequentially(2);

            assertThat(transferRows()).isEqualTo(1);
            assertThat(created.get()).isEqualTo(1);
            assertThat(replayed.get()).isEqualTo(1);
            assertThat(balance(from)).isEqualTo(INITIAL - AMOUNT);
        }
    }

    @Nested
    @SpringBootTest(properties = {"corebank.transfer.lock-mode=PESSIMISTIC", "corebank.transfer.idempotency-mode=CHECK_THEN_INSERT"})
    class CHECK_THEN_INSERT extends Base {

        @Test
        void 순차_재전송은_막는다() {
            resendSequentially(3);

            assertThat(transferRows()).isEqualTo(1);
            assertThat(replayed.get()).isEqualTo(2);
        }

        /**
         * 첫 요청이 커밋 전이면 조회는 "없음"을 보고 INSERT 로 간다 → UNIQUE 인덱스에서 대기 → 첫 요청 커밋 후 위반(500).
         * 이중 이체는 DB 제약이 막았지만, 클라이언트는 성공한 이체에 대해 오류를 받는다(결과 불명).
         */
        @Test
        void 동시_재전송은_UNIQUE_제약에_걸려_일부가_오류로_끝난다() throws Exception {
            resendConcurrently();

            assertThat(transferRows()).isEqualTo(1);
            assertThat(errors("DUPLICATE_KEY")).isPositive();
            assertThat(created.get() + replayed.get() + errors("DUPLICATE_KEY")).isEqualTo(RESENDS);
            assertThat(balance(from)).isEqualTo(INITIAL - AMOUNT);
        }
    }

    @Nested
    @SpringBootTest(properties = {"corebank.transfer.lock-mode=PESSIMISTIC", "corebank.transfer.idempotency-mode=NONE"})
    class NONE extends Base {

        @Test
        void 재전송마다_새_이체가_되어_이중_출금된다() {
            resendSequentially(3);

            assertThat(transferRows()).isEqualTo(3);
            assertThat(replayed.get()).isZero();
            assertThat(balance(from)).isEqualTo(INITIAL - 3 * AMOUNT);
        }
    }
}
