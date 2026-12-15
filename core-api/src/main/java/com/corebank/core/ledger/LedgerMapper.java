package com.corebank.core.ledger;

import java.time.LocalDate;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface LedgerMapper {

    int insert(LedgerEntry entry);

    /**
     * 계좌 거래내역, 최신순(id 내림차순). from·to·cursor 는 null 이면 조건에서 빠진다.
     * cursor = 이전 페이지 마지막 id. 이 id 보다 작은 것부터 limit 건.
     * 주의: 조회 인덱스는 실험 ④ 전까지 일부러 없다(지금은 전체 스캔).
     */
    List<LedgerEntry> findByAccount(@Param("accountId") long accountId,
                                    @Param("from") LocalDate from,
                                    @Param("to") LocalDate to,
                                    @Param("cursor") Long cursor,
                                    @Param("limit") int limit);
}
