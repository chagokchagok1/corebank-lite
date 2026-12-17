package com.corebank.core.transfer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.corebank.core.account.Account;
import com.corebank.core.account.AccountMapper;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.ledger.EntryType;
import com.corebank.core.ledger.LedgerEntry;
import com.corebank.core.ledger.LedgerMapper;
import com.corebank.core.transfer.dto.TransferResponse;

@Service
public class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);

    private final TransferMapper transferMapper;
    private final AccountMapper accountMapper;
    private final LedgerMapper ledgerMapper;
    private final TransactionTemplate tx;
    private final LockMode lockMode;
    private final int optimisticMaxRetries;
    private final IdempotencyMode idempotencyMode;

    public TransferService(TransferMapper transferMapper, AccountMapper accountMapper, LedgerMapper ledgerMapper,
                           PlatformTransactionManager transactionManager, TransferProperties properties) {
        this.transferMapper = transferMapper;
        this.accountMapper = accountMapper;
        this.ledgerMapper = ledgerMapper;
        this.tx = new TransactionTemplate(transactionManager);
        this.lockMode = properties.lockMode();
        this.optimisticMaxRetries = properties.optimisticMaxRetries();
        this.idempotencyMode = properties.idempotencyMode();
        log.info("transfer lock-mode={}, optimistic-max-retries={}, idempotency-mode={}",
                lockMode, optimisticMaxRetries, idempotencyMode);
    }

    /**
     * F-05 이체. 키 선점 → 검증 → 잔액 변경 → 원장 2건 → COMPLETED 를 한 트랜잭션에서 한다(설계 D3).
     * 업무 실패(잔액 부족·해지)는 예외로 롤백하지 않고 FAILED 로 커밋한다. 같은 키 재전송에 같은 실패를 돌려주기 위해서다.
     *
     * 동시성 제어는 lock-mode 로 바꾼다(실험 ①). 낙관적 락 충돌은 트랜잭션 전체를 롤백한 뒤
     * 새 트랜잭션으로 처음부터 다시 한다. 같은 트랜잭션 안에서 다시 읽으면 스냅샷이 아니라도
     * 앞서 선점한 멱등키 행이 남아 재시도가 "이미 처리됨"으로 보이기 때문이다.
     */
    public TransferResult transfer(String idempotencyKey, long fromAccountId, long toAccountId, long amount) {
        for (int attempt = 0; ; attempt++) {
            try {
                return tx.execute(status -> doTransfer(idempotencyKey, fromAccountId, toAccountId, amount));
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= optimisticMaxRetries) {
                    throw new BusinessException(ErrorCode.OPTIMISTIC_LOCK_FAILED);
                }
            }
        }
    }

    private TransferResult doTransfer(String idempotencyKey, long fromAccountId, long toAccountId, long amount) {
        // 1. 기록을 남길 수 없는 요청은 키 선점 전에 거절한다(CHECK·FK 위반으로 500 이 나지 않게).
        if (fromAccountId == toAccountId) {
            throw new BusinessException(ErrorCode.SAME_ACCOUNT);
        }
        Account from = getAccount(fromAccountId);
        Account to = getAccount(toAccountId);

        // 2. 멱등키 선점. 이미 있는 키면 기존 결과 반환 또는 409.
        String requestHash = hash(fromAccountId, toAccountId, amount);
        String storedKey = idempotencyMode == IdempotencyMode.NONE ? UUID.randomUUID().toString() : idempotencyKey;
        Transfer transfer = Transfer.start(storedKey, requestHash, fromAccountId, toAccountId, amount);
        if (!claimKey(transfer)) {
            return replay(idempotencyKey, requestHash);
        }

        // 3. 비관적 락: 잠금을 잡고 최신 잔액을 다시 읽는다. 1의 조회값은 이미 낡았을 수 있다.
        //    재전송(2에서 반환)은 락을 잡지 않도록 키 선점 뒤에 잠근다.
        if (lockMode.isPessimistic()) {
            boolean ordered = lockMode == LockMode.PESSIMISTIC;
            long first = ordered ? Math.min(fromAccountId, toAccountId) : fromAccountId;
            long second = ordered ? Math.max(fromAccountId, toAccountId) : toAccountId;
            Account a = lockAccount(first);
            Account b = lockAccount(second);
            from = a.getId() == fromAccountId ? a : b;
            to = a.getId() == fromAccountId ? b : a;
        }

        // 4. 업무 검증. 실패는 FAILED 로 기록하고 정상 반환(커밋)한다.
        ErrorCode failure = validate(from, to, amount);
        if (failure != null) {
            transfer.fail(failure.name());
            transferMapper.updateResult(transfer);
            return new TransferResult(TransferResponse.from(transfer), false);
        }

        // 5. 잔액 변경(계좌 ID 순) → 원장 2건 → COMPLETED
        from.debit(amount);
        to.credit(amount);
        boolean fromFirst = from.getId() < to.getId();
        updateBalance(fromFirst ? from : to);
        updateBalance(fromFirst ? to : from);

        String txId = UUID.randomUUID().toString();
        ledgerMapper.insert(LedgerEntry.ofTransfer(txId, from.getId(), EntryType.DEBIT,
                amount, from.getBalance(), transfer.getId()));
        ledgerMapper.insert(LedgerEntry.ofTransfer(txId, to.getId(), EntryType.CREDIT,
                amount, to.getBalance(), transfer.getId()));

        transfer.complete();
        transferMapper.updateResult(transfer);
        return new TransferResult(TransferResponse.from(transfer), false);
    }

    /** F-09 이체 상태 조회(원거래 조회). 없으면 요청이 도달하지 않은 것 → 같은 키로 재시도 가능. */
    @Transactional(readOnly = true)
    public TransferResponse find(String idempotencyKey) {
        Transfer transfer = transferMapper.findByIdempotencyKey(idempotencyKey);
        if (transfer == null) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_FOUND);
        }
        return TransferResponse.from(transfer);
    }

    private TransferResult replay(String idempotencyKey, String requestHash) {
        Transfer existing = transferMapper.findByIdempotencyKey(idempotencyKey);
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        return new TransferResult(TransferResponse.from(existing), true);
    }

    /** 멱등키 선점(실험 ②). true = 새 요청이라 처리를 계속한다, false = 이미 있는 키. */
    private boolean claimKey(Transfer transfer) {
        return switch (idempotencyMode) {
            case DB_UNIQUE -> transferMapper.insertIfAbsent(transfer) == 1;
            case CHECK_THEN_INSERT -> {
                // 조회와 INSERT 사이에 같은 키가 끼어들 수 있다(동시 재전송). 그때는 UNIQUE 위반 → 500.
                if (transferMapper.findByIdempotencyKey(transfer.getIdempotencyKey()) != null) {
                    yield false;
                }
                transferMapper.insert(transfer);
                yield true;
            }
            case NONE -> {
                transferMapper.insert(transfer);
                yield true;
            }
        };
    }

    private void updateBalance(Account account) {
        if (lockMode == LockMode.OPTIMISTIC) {
            if (accountMapper.updateBalanceIfVersion(account) == 0) {
                // 트랜잭션 롤백 → transfer() 에서 재시도 또는 409
                throw new OptimisticLockingFailureException("account " + account.getId() + " version changed");
            }
            return;
        }
        accountMapper.updateBalance(account);
    }

    private Account lockAccount(long accountId) {
        Account account = accountMapper.findCustomerAccountByIdForUpdate(accountId);
        if (account == null) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
        }
        return account;
    }

    private ErrorCode validate(Account from, Account to, long amount) {
        if (!from.isActive() || !to.isActive()) {
            return ErrorCode.ACCOUNT_CLOSED;
        }
        if (from.getBalance() < amount) {
            return ErrorCode.INSUFFICIENT_BALANCE;
        }
        return null;
    }

    private Account getAccount(long accountId) {
        Account account = accountMapper.findCustomerAccountById(accountId);
        if (account == null) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
        }
        return account;
    }

    /** 같은 키 + 다른 본문 감지용. 키는 제외하고 본문만 해시한다. */
    private static String hash(long fromAccountId, long toAccountId, long amount) {
        String body = fromAccountId + ":" + toAccountId + ":" + amount;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
