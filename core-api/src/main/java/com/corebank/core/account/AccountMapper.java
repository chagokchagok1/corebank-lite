package com.corebank.core.account;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AccountMapper {

    long nextAccountNoSequence();

    /** INSERT 후 account.id 가 채워진다(useGeneratedKeys). */
    int insert(Account account);

    /** 고객 계좌만 조회한다. 시스템 계좌는 null(외부에 노출하지 않음). */
    Account findCustomerAccountById(long id);
}
