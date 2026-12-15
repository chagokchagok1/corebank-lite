package com.corebank.core.account;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.corebank.core.account.dto.AccountResponse;
import com.corebank.core.account.dto.BalanceResponse;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.customer.CustomerMapper;
import com.corebank.core.ledger.EntryType;
import com.corebank.core.ledger.LedgerEntry;
import com.corebank.core.ledger.LedgerMapper;
import com.corebank.core.ledger.TxType;

@Service
public class AccountService {

    private final AccountMapper accountMapper;
    private final CustomerMapper customerMapper;
    private final LedgerMapper ledgerMapper;

    public AccountService(AccountMapper accountMapper, CustomerMapper customerMapper, LedgerMapper ledgerMapper) {
        this.accountMapper = accountMapper;
        this.customerMapper = customerMapper;
        this.ledgerMapper = ledgerMapper;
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

    /** F-03 입금: 고객 계좌 CREDIT / 시스템 계좌 DEBIT */
    @Transactional
    public BalanceResponse deposit(long accountId, long amount) {
        Account account = getActiveAccount(accountId);
        Account system = getSystemAccount();

        account.credit(amount);
        system.debit(amount);
        return post(account, system, amount, TxType.DEPOSIT);
    }

    /**
     * F-04 출금: 고객 계좌 DEBIT / 시스템 계좌 CREDIT
     * 주의: 락 없이 "조회 → 잔액 확인 → 덮어쓰기"를 한다. 동시 요청 시 잔액 확인과 차감 사이에
     * 경쟁 조건이 생긴다. 실험 ①에서 이 버전을 기준으로 락 방식을 비교한다.
     */
    @Transactional
    public BalanceResponse withdraw(long accountId, long amount) {
        Account account = getActiveAccount(accountId);
        if (account.getBalance() < amount) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
        }
        Account system = getSystemAccount();

        account.debit(amount);
        system.credit(amount);
        return post(system, account, amount, TxType.WITHDRAW);
    }

    /** 잔액 반영 + 원장 2건(같은 txId). credited = 잔액이 늘어난 쪽, debited = 줄어든 쪽. */
    private BalanceResponse post(Account credited, Account debited, long amount, TxType txType) {
        String txId = UUID.randomUUID().toString();

        // UPDATE 는 커밋까지 행 락을 잡는다. 입금·출금이 서로 반대 순서로 갱신하면 데드락이 나므로
        // 항상 계좌 ID 오름차순으로 갱신한다.
        boolean creditedFirst = credited.getId() < debited.getId();
        accountMapper.updateBalance(creditedFirst ? credited : debited);
        accountMapper.updateBalance(creditedFirst ? debited : credited);
        ledgerMapper.insert(LedgerEntry.of(txId, credited.getId(), EntryType.CREDIT,
                amount, credited.getBalance(), txType));
        ledgerMapper.insert(LedgerEntry.of(txId, debited.getId(), EntryType.DEBIT,
                amount, debited.getBalance(), txType));

        Account customer = credited.isSystem() ? debited : credited;
        return new BalanceResponse(customer.getId(), customer.getBalance(), txId);
    }

    private Account getActiveAccount(long accountId) {
        Account account = getAccount(accountId);
        if (!account.isActive()) {
            throw new BusinessException(ErrorCode.ACCOUNT_CLOSED);
        }
        return account;
    }

    private Account getSystemAccount() {
        Account system = accountMapper.findSystemAccount();
        if (system == null) {
            // 시드(scripts/seed.sql)가 안 된 환경. 업무 오류가 아니라 설정 문제다.
            throw new IllegalStateException("시스템 계좌가 없습니다. scripts/reset.sh 로 시드를 넣으세요.");
        }
        return system;
    }

    private Account getAccount(long accountId) {
        Account account = accountMapper.findCustomerAccountById(accountId);
        if (account == null) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
        }
        return account;
    }
}
