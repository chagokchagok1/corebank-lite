package com.corebank.core.batch;

import java.time.LocalDate;

import org.apache.ibatis.annotations.Mapper;

/** 대사 배치의 집합 SQL(tasklet 단계). 건별 처리는 Spring Batch JDBC reader/writer 가 한다. */
@Mapper
public interface ReconMapper {

    int deleteMismatches(LocalDate settleDate);

    int deleteExternalStaging(LocalDate settleDate);

    /** 적재된 대외 파일과 당일 완료 이체를 거래고유번호로 맞춰 본다. 다시 돌려도 같은 결과가 되도록 먼저 지운다. */
    int deleteExternalMismatches(LocalDate settleDate);

    int insertExternalMismatches(LocalDate settleDate);

    /** 일 마감 집계. 재실행하면 덮어쓴다(settle_date UNIQUE). */
    int upsertSettlement(LocalDate settleDate);
}
