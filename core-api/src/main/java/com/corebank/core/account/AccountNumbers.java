package com.corebank.core.account;

/**
 * 계좌번호 형식(설계 D7): 110-NNN-NNNNNN.
 * n = nextval('account_no_seq') 일 때 가운데 3자리 = n / 1,000,000, 끝 6자리 = n % 1,000,000.
 * 한계: n 이 1,000,000,000 이상이면 가운데가 4자리가 되므로 거절한다(DB CHECK 와 같은 규칙).
 */
public final class AccountNumbers {

    static final String BRANCH_PREFIX = "110";
    static final long MAX_SEQUENCE = 999_999_999L;

    private AccountNumbers() {
    }

    public static String format(long sequence) {
        if (sequence < 1 || sequence > MAX_SEQUENCE) {
            throw new IllegalArgumentException("계좌번호 일련번호 범위 초과: " + sequence);
        }
        return String.format("%s-%03d-%06d", BRANCH_PREFIX, sequence / 1_000_000, sequence % 1_000_000);
    }
}
