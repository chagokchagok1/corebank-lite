package com.corebank.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.CannotCreateTransactionException;

import com.corebank.core.account.AccountService;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.customer.CustomerService;

/**
 * 실험 ① 동시 이체 통합 테스트. 스레드마다 별도 트랜잭션이 커밋되어야 하므로 롤백하지 않는다.
 * 테스트용 고객·계좌가 로컬 DB 에 남는다(불변식은 지킨다). 실험 전에는 scripts/reset.sh 로 초기화한다.
 *
 * NONE(락 없음)은 일부러 정합성을 깨므로 여기서 돌리지 않고 k6 실험으로 재현한다.
 */
class TransferConcurrencyTest {

    static final int THREADS = 50;
    static final long INITIAL = 100_000;
    static final long AMOUNT = 100;

    abstract static class Base {

        @Autowired
        CustomerService customerService;

        @Autowired
        AccountService accountService;

        @Autowired
        TransferService transferService;

        @Autowired
        JdbcTemplate jdbc;

        long a;
        long b;

        final AtomicInteger completed = new AtomicInteger();
        final ConcurrentHashMap<String, AtomicInteger> failures = new ConcurrentHashMap<>();

        @BeforeEach
        void setUp() {
            long customerId = customerService.register("동시성테스트").customerId();
            a = accountService.open(customerId).accountId();
            b = accountService.open(customerId).accountId();
            accountService.deposit(a, INITIAL);
            accountService.deposit(b, INITIAL);
        }

        /** THREADS 개 이체를 동시에 출발시킨다. reverseEvery > 0 이면 그 간격마다 B→A 로 보낸다(양방향). */
        void runConcurrently(int reverseEvery) throws Exception {
            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                boolean reverse = reverseEvery > 0 && i % reverseEvery == 0;
                long from = reverse ? b : a;
                long to = reverse ? a : b;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        TransferResult r = transferService.transfer(UUID.randomUUID().toString(), from, to, AMOUNT);
                        if ("COMPLETED".equals(r.response().status())) {
                            completed.incrementAndGet();
                        } else {
                            fail(r.response().failReason());
                        }
                    } catch (BusinessException e) {
                        fail(e.getErrorCode().name());
                    } catch (PessimisticLockingFailureException e) {
                        fail("LOCK_CONFLICT");
                    } catch (CannotCreateTransactionException e) {
                        // 데드락 감지(1초)를 기다리는 동안 커넥션 풀(10)이 고갈되어 30초 안에 커넥션을 못 받은 요청
                        fail("POOL_TIMEOUT");
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
            pool.shutdown();
        }

        void fail(String code) {
            failures.computeIfAbsent(code, k -> new AtomicInteger()).incrementAndGet();
        }

        int failures(String code) {
            AtomicInteger n = failures.get(code);
            return n == null ? 0 : n.get();
        }

        long balance(long accountId) {
            return jdbc.queryForObject("SELECT balance FROM account WHERE id = ?", Long.class, accountId);
        }

        /** 두 계좌 합 보존 + 각 계좌 잔액 = 원장 순합계(I4) = 마지막 balance_after(I7) */
        void assertConsistent() {
            assertThat(balance(a) + balance(b)).isEqualTo(2 * INITIAL);
            for (long id : new long[] {a, b}) {
                Long net = jdbc.queryForObject(
                        "SELECT SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE -amount END) FROM ledger_entry WHERE account_id = ?",
                        Long.class, id);
                Long lastAfter = jdbc.queryForObject(
                        "SELECT balance_after FROM ledger_entry WHERE account_id = ? ORDER BY id DESC LIMIT 1",
                        Long.class, id);
                assertThat(balance(id)).as("I4 account %d", id).isEqualTo(net);
                assertThat(balance(id)).as("I7 account %d", id).isEqualTo(lastAfter);
            }
            Integer completedRows = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM transfer WHERE status = 'COMPLETED' AND from_account_id IN (?, ?)",
                    Integer.class, a, b);
            assertThat(completedRows).isEqualTo(completed.get());
        }
    }

    @Nested
    @SpringBootTest(properties = "corebank.transfer.lock-mode=PESSIMISTIC")
    class 비관적_락 extends Base {

        @Test
        void 같은_계좌에서_동시에_출금해도_갱신_손실이_없다() throws Exception {
            runConcurrently(0);

            assertThat(completed.get()).isEqualTo(THREADS);
            assertThat(balance(a)).isEqualTo(INITIAL - THREADS * AMOUNT);
            assertConsistent();
        }

        @Test
        void 양방향_동시_이체도_ID_순으로_잠가서_데드락이_없다() throws Exception {
            runConcurrently(2);

            assertThat(failures("LOCK_CONFLICT")).isZero();
            assertThat(completed.get()).isEqualTo(THREADS);
            assertThat(balance(a)).isEqualTo(INITIAL);   // 25건씩 서로 보냄
            assertConsistent();
        }
    }

    @Nested
    @SpringBootTest(properties = "corebank.transfer.lock-mode=PESSIMISTIC_UNORDERED")
    class 비관적_락_순서_미정렬 extends Base {

        @Test
        void 양방향_동시_이체에서_데드락이_나지만_롤백되어_정합성은_지킨다() throws Exception {
            runConcurrently(2);

            assertThat(failures("LOCK_CONFLICT")).isPositive();
            // 데드락 대기로 풀이 고갈되면 커넥션 획득 타임아웃도 난다(k6 실험에서도 관측). 어느 쪽이든 롤백이다.
            assertThat(completed.get() + failures("LOCK_CONFLICT") + failures("POOL_TIMEOUT")).isEqualTo(THREADS);
            assertConsistent();
        }
    }

    @Nested
    @SpringBootTest(properties = {"corebank.transfer.lock-mode=OPTIMISTIC", "corebank.transfer.optimistic-max-retries=0"})
    class 낙관적_락_재시도_없음 extends Base {

        @Test
        void 충돌한_요청은_409로_실패하고_성공한_건만_반영된다() throws Exception {
            runConcurrently(0);

            assertThat(failures("OPTIMISTIC_LOCK_FAILED")).isPositive();
            assertThat(completed.get() + failures("OPTIMISTIC_LOCK_FAILED")).isEqualTo(THREADS);
            assertThat(balance(a)).isEqualTo(INITIAL - completed.get() * AMOUNT);
            assertConsistent();
        }
    }

    @Nested
    @SpringBootTest(properties = {"corebank.transfer.lock-mode=OPTIMISTIC", "corebank.transfer.optimistic-max-retries=" + THREADS})
    class 낙관적_락_재시도 extends Base {

        /** 충돌은 "그 사이 다른 요청이 커밋됨"을 뜻하므로 재시도가 THREADS - 1 번이면 모두 성공한다. */
        @Test
        void 재시도_횟수가_충분하면_모두_성공한다() throws Exception {
            runConcurrently(0);

            assertThat(completed.get()).isEqualTo(THREADS);
            assertThat(balance(a)).isEqualTo(INITIAL - THREADS * AMOUNT);
            assertConsistent();
        }
    }
}
