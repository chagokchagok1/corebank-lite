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

    /** 실험 ① 비관적 락. 행 잠금(FOR NO KEY UPDATE)을 잡고 조회한다. 트랜잭션 안에서만 의미가 있다. */
    Account findCustomerAccountByIdForUpdate(long id);

    /** 실험 ① 낙관적 락. 조회 때의 version 과 같을 때만 갱신한다. 반환값 0 = 그 사이 다른 요청이 바꿈. */
    int updateBalanceIfVersion(Account account);
}
