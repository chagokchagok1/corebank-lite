package com.corebank.core.account;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AccountMapper {

    long nextAccountNoSequence();

    /** INSERT 후 account.id 가 채워진다(useGeneratedKeys). */
    int insert(Account account);

    /** 고객 계좌만 조회한다. 시스템 계좌는 null(외부에 노출하지 않음). */
    Account findCustomerAccountById(long id);

    /** 입출금 상대편 시스템 계좌(1개, 설계 D1). */
    Account findSystemAccount();

    /**
     * 메모리에서 계산한 잔액을 그대로 덮어쓴다.
     * 실험 ① "락 없음" 기준 버전: 조회~갱신 사이에 다른 요청이 끼면 갱신 손실(lost update)이 난다.
     */
    int updateBalance(Account account);
}
