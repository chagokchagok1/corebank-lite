package com.corebank.core.ledger;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface LedgerMapper {

    int insert(LedgerEntry entry);
}
