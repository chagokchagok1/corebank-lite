package com.corebank.core.batch;

import java.time.LocalDate;

/** 대사 불일치 1건(recon_mismatch 행). */
public record ReconMismatch(
        LocalDate settleDate,
        String source,
        String mismatchType,
        String txRef,
        Long internalAmount,
        Long externalAmount,
        String detail
) {
    public static final String LEDGER = "LEDGER";

    /**
     * 원장 대사 규칙. 불일치가 없으면 null(청크에서 걸러진다).
     *   분개가 2건이 아님 → MISSING_ENTRY (이체·입출금은 항상 차변 1 + 대변 1)
     *   차변 합 ≠ 대변 합 → UNBALANCED
     */
    public static ReconMismatch ofLedger(LocalDate settleDate, LedgerTxSummary tx) {
        if (tx.entryCount() != 2) {
            return new ReconMismatch(settleDate, LEDGER, "MISSING_ENTRY", tx.txId(),
                    tx.debitSum(), tx.creditSum(), "분개 " + tx.entryCount() + "건");
        }
        if (tx.debitSum() != tx.creditSum()) {
            return new ReconMismatch(settleDate, LEDGER, "UNBALANCED", tx.txId(),
                    tx.debitSum(), tx.creditSum(), "차변 " + tx.debitSum() + " / 대변 " + tx.creditSum());
        }
        return null;
    }
}
