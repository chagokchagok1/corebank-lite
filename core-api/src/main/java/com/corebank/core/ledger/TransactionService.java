package com.corebank.core.ledger;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.corebank.core.account.AccountService;
import com.corebank.core.common.error.BusinessException;
import com.corebank.core.common.error.ErrorCode;
import com.corebank.core.ledger.dto.TransactionItem;
import com.corebank.core.ledger.dto.TransactionPageResponse;

@Service
public class TransactionService {

    private final LedgerMapper ledgerMapper;
    private final AccountService accountService;

    public TransactionService(LedgerMapper ledgerMapper, AccountService accountService) {
        this.ledgerMapper = ledgerMapper;
        this.accountService = accountService;
    }

    /**
     * F-06 거래내역 조회(커서 페이징). size+1 건을 읽어서 남는 1건이 있으면 다음 페이지가 있다고 본다.
     * OFFSET 방식과의 비교는 실험 ④에서 한다.
     */
    @Transactional(readOnly = true)
    public TransactionPageResponse find(long accountId, LocalDate from, LocalDate to, Long cursor, int size) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "from 은 to 보다 늦을 수 없습니다.");
        }
        accountService.find(accountId); // 없거나 시스템 계좌면 404

        List<LedgerEntry> rows = ledgerMapper.findByAccount(accountId, from, to, cursor, size + 1);
        boolean hasNext = rows.size() > size;
        List<LedgerEntry> page = hasNext ? rows.subList(0, size) : rows;

        Long nextCursor = hasNext ? page.get(page.size() - 1).getId() : null;
        return new TransactionPageResponse(page.stream().map(TransactionItem::from).toList(), nextCursor);
    }
}
