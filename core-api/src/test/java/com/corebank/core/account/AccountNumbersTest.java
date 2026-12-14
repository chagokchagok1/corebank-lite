package com.corebank.core.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AccountNumbersTest {

    @Test
    void 경계값_포맷() {
        assertThat(AccountNumbers.format(1)).isEqualTo("110-000-000001");
        assertThat(AccountNumbers.format(999_999)).isEqualTo("110-000-999999");
        assertThat(AccountNumbers.format(1_000_000)).isEqualTo("110-001-000000");
        assertThat(AccountNumbers.format(999_999_999)).isEqualTo("110-999-999999");
    }

    @Test
    void 범위_밖은_거절() {
        assertThatThrownBy(() -> AccountNumbers.format(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AccountNumbers.format(1_000_000_000L)).isInstanceOf(IllegalArgumentException.class);
    }
}
