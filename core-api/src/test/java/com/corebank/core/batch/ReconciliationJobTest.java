package com.corebank.core.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.corebank.core.account.AccountService;
import com.corebank.core.customer.CustomerService;

/**
 * 실험 ③ 대사 배치 통합 테스트. 다른 데이터와 섞이지 않게 거래일 2001-01-01 에 작은 데이터를 만들고 끝나면 지운다.
 *
 * 이체 6건(각 1,000원)에 불일치 6건을 심는다.
 *   T2 UNBALANCED(대변 1,001) · T3 MISSING_ENTRY(대변 없음)                      ← 원장
 *   T4 파일 누락 · T5 파일 금액 1,010 · T6 파일 중복 · FAKE 파일에만 있음            ← 대외 파일
 */
@SpringBootTest
class ReconciliationJobTest {

    static final LocalDate DAY = LocalDate.of(2001, 1, 1);

    @Autowired
    JobOperator jobOperator;

    @Autowired
    Job reconciliationJob;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    CustomerService customerService;

    @Autowired
    AccountService accountService;

    @TempDir
    Path tempDir;

    Path externalFile;
    String prefix;

    @BeforeEach
    void setUp() throws Exception {
        cleanUp();
        long customerId = customerService.register("대사테스트").customerId();
        long a = accountService.open(customerId).accountId();
        long b = accountService.open(customerId).accountId();
        prefix = "R" + UUID.randomUUID().toString().substring(0, 8);

        for (int i = 1; i <= 6; i++) {
            String key = prefix + "-T" + i;
            Long transferId = jdbc.queryForObject("""
                    INSERT INTO transfer (idempotency_key, request_hash, from_account_id, to_account_id, amount, status, completed_at)
                    VALUES (?, 'h', ?, ?, 1000, 'COMPLETED', TIMESTAMPTZ '2001-01-01 10:00:00+09')
                    RETURNING id
                    """, Long.class, key, a, b);
            String txId = prefix + "-tx" + i;
            insertEntry(txId, a, "DEBIT", 1000, transferId);
            if (i == 2) {
                insertEntry(txId, b, "CREDIT", 1001, transferId);
            } else if (i != 3) {
                insertEntry(txId, b, "CREDIT", 1000, transferId);
            }
        }

        externalFile = tempDir.resolve("external.csv");
        Files.writeString(externalFile, String.join("\n",
                "tx_ref,amount,result_code,processed_at",
                prefix + "-T1,1000,0000,2001-01-01T10:00:00+09:00",
                prefix + "-T2,1000,0000,2001-01-01T10:00:00+09:00",
                prefix + "-T3,1000,0000,2001-01-01T10:00:00+09:00",
                prefix + "-T5,1010,0000,2001-01-01T10:00:00+09:00",
                prefix + "-T6,1000,0000,2001-01-01T10:00:00+09:00",
                prefix + "-T6,1000,0000,2001-01-01T10:00:00+09:00",
                prefix + "-FAKE,5000,0000,2001-01-01T23:59:59+09:00") + "\n");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM recon_mismatch WHERE settle_date = ?", DAY);
        jdbc.update("DELETE FROM recon_external_staging WHERE settle_date = ?", DAY);
        jdbc.update("DELETE FROM settlement WHERE settle_date = ?", DAY);
        jdbc.update("DELETE FROM ledger_entry WHERE tx_date = ?", DAY);
        jdbc.update("DELETE FROM transfer WHERE completed_at >= TIMESTAMPTZ '2001-01-01 00:00:00+09' "
                + "AND completed_at < TIMESTAMPTZ '2001-01-02 00:00:00+09'");
    }

    @Test
    void 원장_대사와_대외_파일_대사로_주입한_불일치를_유형별로_모두_찾는다() throws Exception {
        JobExecution execution = jobOperator.start(reconciliationJob, params("run1", null));

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(mismatches()).containsExactlyInAnyOrder(
                "LEDGER:UNBALANCED:" + prefix + "-tx2",
                "LEDGER:MISSING_ENTRY:" + prefix + "-tx3",
                "EXTERNAL:MISSING_IN_EXTERNAL:" + prefix + "-T4",
                "EXTERNAL:AMOUNT_MISMATCH:" + prefix + "-T5",
                "EXTERNAL:DUPLICATE_IN_EXTERNAL:" + prefix + "-T6",
                "EXTERNAL:MISSING_IN_INTERNAL:" + prefix + "-FAKE");

        Map<String, Object> settlement = jdbc.queryForMap(
                "SELECT total_tx_count, mismatch_count FROM settlement WHERE settle_date = ?", DAY);
        assertThat(settlement).containsEntry("total_tx_count", 6L).containsEntry("mismatch_count", 6L);
    }

    /** chunk 2, 3번째 거래에서 장애 → 1번째 청크(2건)만 커밋. 같은 파라미터로 재시작하면 3번째부터 이어서 한다. */
    @Test
    void 중단_후_같은_파라미터로_재시작하면_이어서_처리하고_결과가_중복되지_않는다() throws Exception {
        JobExecution first = jobOperator.start(reconciliationJob, params("restart", 3L));
        assertThat(first.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(step(first, "ledgerReconStep").getCommitCount()).isEqualTo(1);

        JobExecution second = jobOperator.start(reconciliationJob, params("restart", null));

        assertThat(second.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(second.getJobInstance().getInstanceId()).isEqualTo(first.getJobInstance().getInstanceId());
        assertThat(step(second, "ledgerReconStep").getReadCount()).isEqualTo(4);   // 6건 중 커밋된 2건은 건너뜀
        assertThat(mismatches()).hasSize(6).doesNotHaveDuplicates();
    }

    /** 이전 결과를 지우지 않고 새 실행으로 처음부터 돌리면 장애 전에 기록한 원장 불일치가 중복된다(깨지는 버전). */
    @Test
    void 이전_결과를_지우지_않고_새로_실행하면_결과가_중복된다() throws Exception {
        jobOperator.start(reconciliationJob, params("nocleanup-1", 4L));   // 첫 청크에서 tx2 가 기록됨

        JobParameters again = new JobParametersBuilder(params("nocleanup-2", null))
                .addString("cleanup", "false", false)
                .toJobParameters();
        JobExecution second = jobOperator.start(reconciliationJob, again);

        assertThat(second.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        List<String> found = mismatches();
        assertThat(found).hasSize(7);
        assertThat(found).filteredOn(m -> m.endsWith("-tx2")).hasSize(2);
    }

    private JobParameters params(String run, Long failAtItem) {
        JobParametersBuilder builder = new JobParametersBuilder()
                .addLocalDate("settleDate", DAY)
                .addString("externalFile", externalFile.toString())
                .addLong("chunkSize", 2L)
                .addString("run", prefix + "-" + run);
        if (failAtItem != null) {
            builder.addLong("failAtItem", failAtItem, false);
        }
        return builder.toJobParameters();
    }

    private List<String> mismatches() {
        return jdbc.queryForList(
                "SELECT source || ':' || mismatch_type || ':' || tx_ref FROM recon_mismatch WHERE settle_date = ?",
                String.class, DAY);
    }

    private StepExecution step(JobExecution execution, String name) {
        return execution.getStepExecutions().stream()
                .filter(s -> s.getStepName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private void insertEntry(String txId, long accountId, String type, long amount, long transferId) {
        jdbc.update("""
                INSERT INTO ledger_entry (tx_id, account_id, entry_type, amount, balance_after, tx_type, transfer_id, tx_date)
                VALUES (?, ?, ?, ?, 0, 'TRANSFER', ?, ?)
                """, txId, accountId, type, amount, transferId, DAY);
    }
}
