package com.corebank.core.account;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.corebank.core.account.dto.AccountResponse;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.customer.CustomerMapper;

@Service
public class AccountService {

    private final AccountMapper accountMapper;
    private final CustomerMapper customerMapper;

    public AccountService(AccountMapper accountMapper, CustomerMapper customerMapper) {
        this.accountMapper = accountMapper;
        this.customerMapper = customerMapper;
    }

    /** F-02 계좌 개설. 시퀀스는 롤백돼도 되돌아가지 않으므로 계좌번호에 빈 번호가 생길 수 있다(정상). */
    @Transactional
    public AccountResponse open(long customerId) {
        if (!customerMapper.existsById(customerId)) {
            throw new BusinessException(ErrorCode.CUSTOMER_NOT_FOUND);
        }
        String accountNo = AccountNumbers.format(accountMapper.nextAccountNoSequence());
        Account account = Account.open(customerId, accountNo);
        accountMapper.insert(account);
        // 응답은 DB 기본값(balance, status)이 반영된 행으로 만든다.
        return AccountResponse.from(getAccount(account.getId()));
    }

    @Transactional(readOnly = true)
    public AccountResponse find(long accountId) {
        return AccountResponse.from(getAccount(accountId));
    }

    private Account getAccount(long accountId) {
        Account account = accountMapper.findCustomerAccountById(accountId);
        if (account == null) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
        }
        return account;
    }
}
