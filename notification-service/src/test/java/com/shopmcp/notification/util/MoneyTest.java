package com.shopmcp.notification.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void convertsToAndFromMinorUnits() {
        assertThat(Money.toMinorUnits(new BigDecimal("1299.00"))).isEqualTo(129_900L);
        assertThat(Money.toMinorUnits(new BigDecimal("0.5"))).isEqualTo(50L);
        assertThat(Money.fromMinorUnits(264_700L)).isEqualByComparingTo("2647.00");
        assertThat(Money.fromMinorUnits(264_700L).scale()).isEqualTo(2);
    }

    @Test
    void rejectsSubPaisaAmounts() {
        assertThatThrownBy(() -> Money.toMinorUnits(new BigDecimal("1.005")))
                .isInstanceOf(ArithmeticException.class);
    }
}
