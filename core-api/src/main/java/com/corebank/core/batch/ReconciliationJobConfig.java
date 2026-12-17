package com.corebank.core.batch;

import java.time.LocalDate;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.JobScope;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.batch.infrastructure.item.database.JdbcBatchItemWriter;
import org.springframework.batch.infrastructure.item.database.JdbcCursorItemReader;
import org.springframework.batch.infrastructure.item.database.builder.JdbcBatchItemWriterBuilder;
import org.springframework.batch.infrastructure.item.database.builder.JdbcCursorItemReaderBuilder;
import org.springframework.batch.infrastructure.item.file.FlatFileItemReader;
import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 실험 ③ 일 대사 배치.
 *
 * <pre>
 * prepare → ledgerRecon → externalLoad → externalRecon → settlement
 *   prepare        : 같은 날짜의 이전 결과·적재분 삭제(처음 실행할 때만. 재시작 시 완료된 단계는 건너뛴다)
 *   ledgerRecon    : 원장 내부 대사. 거래(tx_id)별 차변 합 = 대변 합, 분개 2건 (청크)
 *   externalLoad   : 대외 결과 파일 → recon_external_staging 적재 (청크)
 *   externalRecon  : 파일 vs 당일 완료 이체, 거래고유번호로 대사 (집합 SQL)
 *   settlement     : 일 마감 집계(settlement) 기록
 * </pre>
 *
 * Job 파라미터
 * <ul>
 *   <li>settleDate (LocalDate, 식별) 대사 기준일</li>
 *   <li>externalFile (String, 식별) 대외 결과 파일 경로</li>
 *   <li>chunkSize (Long, 식별) 청크 크기. 기본 1000</li>
 *   <li>run (String, 식별) 같은 조건을 새 실행으로 반복 측정할 때 바꾼다</li>
 *   <li>failAtItem (Long, 비식별) ledgerRecon 에서 N번째 거래 처리 중 강제 실패(재시작 실험)</li>
 *   <li>cleanup (String, 비식별) false 면 prepare 가 이전 결과를 지우지 않는다(재실행 중복 재현용)</li>
 * </ul>
 * 같은 식별 파라미터로 다시 실행하면 새로 시작하지 않고, 실패한 단계의 마지막 커밋 지점부터 이어서 한다.
 */
@Configuration
public class ReconciliationJobConfig {

    public static final String JOB_NAME = "reconciliationJob";
    private static final int DEFAULT_CHUNK_SIZE = 1000;
    private static final Logger log = LoggerFactory.getLogger(ReconciliationJobConfig.class);

    @Bean
    public Job reconciliationJob(JobRepository jobRepository, Step reconPrepareStep, Step ledgerReconStep,
                                 Step externalLoadStep, Step externalReconStep, Step settlementStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(reconPrepareStep)
                .next(ledgerReconStep)
                .next(externalLoadStep)
                .next(externalReconStep)
                .next(settlementStep)
                .build();
    }

    // ---- prepare ----

    @Bean
    @JobScope
    public Step reconPrepareStep(JobRepository jobRepository, PlatformTransactionManager tm, ReconMapper reconMapper,
                                 @Value("#{jobParameters['settleDate']}") LocalDate settleDate,
                                 @Value("#{jobParameters['cleanup']}") String cleanup) {
        return new StepBuilder("reconPrepareStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    if ("false".equals(cleanup)) {
                        log.warn("cleanup=false: 이전 대사 결과를 지우지 않습니다(재실행 중복 재현용)");
                        return RepeatStatus.FINISHED;
                    }
                    int mismatches = reconMapper.deleteMismatches(settleDate);
                    int staged = reconMapper.deleteExternalStaging(settleDate);
                    log.info("prepare {}: 이전 불일치 {}건, 적재분 {}건 삭제", settleDate, mismatches, staged);
                    return RepeatStatus.FINISHED;
                }, tm)
                .build();
    }

    // ---- ledgerRecon: 원장 내부 대사 ----

    @Bean
    @JobScope
    public Step ledgerReconStep(JobRepository jobRepository, PlatformTransactionManager tm,
                                @Value("#{jobParameters['chunkSize']}") Long chunkSize,
                                JdbcCursorItemReader<LedgerTxSummary> ledgerReader,
                                ItemProcessor<LedgerTxSummary, ReconMismatch> ledgerReconProcessor,
                                JdbcBatchItemWriter<ReconMismatch> mismatchWriter) {
        return new StepBuilder("ledgerReconStep", jobRepository)
                .<LedgerTxSummary, ReconMismatch>chunk(chunkSize(chunkSize))
                .transactionManager(tm)
                .reader(ledgerReader)
                .processor(ledgerReconProcessor)
                .writer(mismatchWriter)
                .build();
    }

    /**
     * 당일 분개를 거래별로 묶어 tx_id 순으로 읽는다. 커서(fetchSize)로 스트리밍한다.
     * PG 드라이버는 autoCommit 이 켜져 있으면 fetchSize 를 무시하고 결과 전체를 메모리에 올리므로 끈다.
     * 재시작 시에는 같은 쿼리를 다시 열고 이미 처리한 건수만큼 건너뛴다(그래서 ORDER BY 가 필요하다).
     */
    @Bean
    @StepScope
    public JdbcCursorItemReader<LedgerTxSummary> ledgerReader(DataSource dataSource,
                                                              @Value("#{jobParameters['settleDate']}") LocalDate settleDate) {
        return new JdbcCursorItemReaderBuilder<LedgerTxSummary>()
                .name("ledgerReader")
                .dataSource(dataSource)
                .sql("""
                        SELECT tx_id,
                               SUM(CASE WHEN entry_type = 'DEBIT'  THEN amount ELSE 0 END) AS debit_sum,
                               SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE 0 END) AS credit_sum,
                               COUNT(*) AS entry_count
                        FROM ledger_entry
                        WHERE tx_date = ?
                        GROUP BY tx_id
                        ORDER BY tx_id
                        """)
                .preparedStatementSetter(ps -> ps.setObject(1, settleDate))
                .rowMapper((rs, i) -> new LedgerTxSummary(rs.getString("tx_id"), rs.getLong("debit_sum"),
                        rs.getLong("credit_sum"), rs.getInt("entry_count")))
                .fetchSize(1000)
                .connectionAutoCommit(false)
                .build();
    }

    @Bean
    @StepScope
    public ItemProcessor<LedgerTxSummary, ReconMismatch> ledgerReconProcessor(
            @Value("#{jobParameters['settleDate']}") LocalDate settleDate,
            @Value("#{jobParameters['failAtItem']}") Long failAtItem) {
        long[] seen = {0};
        return tx -> {
            // 재시작 실험용 장애 주입. 이 청크는 롤백되고, 직전 청크까지가 재시작 지점이 된다.
            if (failAtItem != null && failAtItem > 0 && ++seen[0] == failAtItem) {
                throw new IllegalStateException("장애 주입: ledgerRecon " + failAtItem + "번째 거래에서 중단");
            }
            return ReconMismatch.ofLedger(settleDate, tx);
        };
    }

    @Bean
    public JdbcBatchItemWriter<ReconMismatch> mismatchWriter(DataSource dataSource) {
        return new JdbcBatchItemWriterBuilder<ReconMismatch>()
                .dataSource(dataSource)
                .sql("""
                        INSERT INTO recon_mismatch
                            (settle_date, source, mismatch_type, tx_ref, internal_amount, external_amount, detail)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """)
                .itemPreparedStatementSetter((m, ps) -> {
                    ps.setObject(1, m.settleDate());
                    ps.setString(2, m.source());
                    ps.setString(3, m.mismatchType());
                    ps.setString(4, m.txRef());
                    ps.setObject(5, m.internalAmount());
                    ps.setObject(6, m.externalAmount());
                    ps.setString(7, m.detail());
                })
                .build();
    }

    // ---- externalLoad: 대외 결과 파일 적재 ----

    @Bean
    @JobScope
    public Step externalLoadStep(JobRepository jobRepository, PlatformTransactionManager tm,
                                 @Value("#{jobParameters['chunkSize']}") Long chunkSize,
                                 FlatFileItemReader<ExternalRecord> externalFileReader,
                                 JdbcBatchItemWriter<ExternalRecord> externalStagingWriter) {
        return new StepBuilder("externalLoadStep", jobRepository)
                .<ExternalRecord, ExternalRecord>chunk(chunkSize(chunkSize))
                .transactionManager(tm)
                .reader(externalFileReader)
                .writer(externalStagingWriter)
                .build();
    }

    /** 재시작 시 마지막 커밋까지 읽은 줄 수를 실행 컨텍스트에서 꺼내 그 다음 줄부터 읽는다. */
    @Bean
    @StepScope
    public FlatFileItemReader<ExternalRecord> externalFileReader(
            @Value("#{jobParameters['externalFile']}") String externalFile) {
        return new FlatFileItemReaderBuilder<ExternalRecord>()
                .name("externalFileReader")
                .resource(new FileSystemResource(externalFile))
                .encoding("UTF-8")
                .linesToSkip(1)
                .lineMapper(ExternalRecord::parse)
                .build();
    }

    @Bean
    @StepScope
    public JdbcBatchItemWriter<ExternalRecord> externalStagingWriter(DataSource dataSource,
            @Value("#{jobParameters['settleDate']}") LocalDate settleDate) {
        return new JdbcBatchItemWriterBuilder<ExternalRecord>()
                .dataSource(dataSource)
                .sql("""
                        INSERT INTO recon_external_staging (settle_date, line_no, tx_ref, amount, result_code, processed_at)
                        VALUES (?, ?, ?, ?, ?, CAST(? AS timestamptz))
                        """)
                .itemPreparedStatementSetter((r, ps) -> {
                    ps.setObject(1, settleDate);
                    ps.setLong(2, r.lineNo());
                    ps.setString(3, r.txRef());
                    ps.setLong(4, r.amount());
                    ps.setString(5, r.resultCode());
                    ps.setString(6, r.processedAt().isEmpty() ? null : r.processedAt());
                })
                .build();
    }

    // ---- externalRecon: 파일 vs 이체 ----

    @Bean
    @JobScope
    public Step externalReconStep(JobRepository jobRepository, PlatformTransactionManager tm, ReconMapper reconMapper,
                                  @Value("#{jobParameters['settleDate']}") LocalDate settleDate) {
        return new StepBuilder("externalReconStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    // 한 트랜잭션: 지우고 다시 넣으므로 이 단계만 재실행돼도 결과가 중복되지 않는다.
                    reconMapper.deleteExternalMismatches(settleDate);
                    int found = reconMapper.insertExternalMismatches(settleDate);
                    contribution.incrementWriteCount(found);
                    log.info("externalRecon {}: 불일치 {}건", settleDate, found);
                    return RepeatStatus.FINISHED;
                }, tm)
                .build();
    }

    // ---- settlement ----

    @Bean
    @JobScope
    public Step settlementStep(JobRepository jobRepository, PlatformTransactionManager tm, ReconMapper reconMapper,
                               @Value("#{jobParameters['settleDate']}") LocalDate settleDate) {
        return new StepBuilder("settlementStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    reconMapper.upsertSettlement(settleDate);
                    return RepeatStatus.FINISHED;
                }, tm)
                .build();
    }

    private static int chunkSize(Long chunkSize) {
        return chunkSize == null ? DEFAULT_CHUNK_SIZE : chunkSize.intValue();
    }
}
