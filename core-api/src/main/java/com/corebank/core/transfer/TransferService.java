package com.corebank.core.transfer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    private final TransferMapper transferMapper;
    private final AccountMapper accountMapper;
    private final LedgerMapper ledgerMapper;

    public TransferService(TransferMapper transferMapper, AccountMapper accountMapper, LedgerMapper ledgerMapper) {
        this.transferMapper = transferMapper;
        this.accountMapper = accountMapper;
        this.ledgerMapper = ledgerMapper;
    }

    /**
     * F-05 이체. 키 선점 → 검증 → 잔액 변경 → 원장 2건 → COMPLETED 를 한 트랜잭션에서 한다(설계 D3).
     * 업무 실패(잔액 부족·해지)는 예외로 롤백하지 않고 FAILED 로 커밋한다. 같은 키 재전송에 같은 실패를 돌려주기 위해서다.
     * 주의: 출금과 마찬가지로 락 없이 "조회 → 확인 → 덮어쓰기"를 한다(실험 ① 기준 버전).
     */
    @Transactional
    public TransferResult transfer(String idempotencyKey, long fromAccountId, long toAccountId, long amount) {
        // 1. 기록을 남길 수 없는 요청은 키 선점 전에 거절한다(CHECK·FK 위반으로 500 이 나지 않게).
        if (fromAccountId == toAccountId) {
            throw new BusinessException(ErrorCode.SAME_ACCOUNT);
        }
        Account from = getAccount(fromAccountId);
        Account to = getAccount(toAccountId);

        // 2. 멱등키 선점. 0이면 이미 있는 키 → 기존 결과 반환 또는 409.
        String requestHash = hash(fromAccountId, toAccountId, amount);
        Transfer transfer = Transfer.start(idempotencyKey, requestHash, fromAccountId, toAccountId, amount);
        if (transferMapper.insertIfAbsent(transfer) == 0) {
            return replay(idempotencyKey, requestHash);
        }

        // 3. 업무 검증. 실패는 FAILED 로 기록하고 정상 반환(커밋)한다.
        ErrorCode failure = validate(from, to, amount);
        if (failure != null) {
            transfer.fail(failure.name());
            transferMapper.updateResult(transfer);
            return new TransferResult(TransferResponse.from(transfer), false);
        }

        // 4. 잔액 변경(계좌 ID 순) → 원장 2건 → COMPLETED
        from.debit(amount);
        to.credit(amount);
        boolean fromFirst = from.getId() < to.getId();
        accountMapper.updateBalance(fromFirst ? from : to);
        accountMapper.updateBalance(fromFirst ? to : from);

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
