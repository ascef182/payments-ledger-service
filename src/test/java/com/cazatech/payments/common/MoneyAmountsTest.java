package com.cazatech.payments.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyAmountsTest {

    @ParameterizedTest
    @CsvSource({
            "12.34, usd, 1234",
            "-5.00, brl, -500",
            "1000, jpy, 1000",
            "0.1, eur, 10",
            "'1,250.00', usd, 125000"
    })
    void convertsDecimalsToMinorUnits(String decimal, String currency, long expected) {
        assertThat(MoneyAmounts.toMinorUnits(decimal, currency)).isEqualTo(expected);
    }

    @Test
    void rejectsMorePrecisionThanTheCurrencyHas() {
        assertThatThrownBy(() -> MoneyAmounts.toMinorUnits("1.005", "USD"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MoneyAmounts.toMinorUnits("10.5", "JPY"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void blankAmountIsZero() {
        assertThat(MoneyAmounts.toMinorUnits(" ", "USD")).isZero();
    }

    @Test
    void normalizesAndValidatesCurrencyCodes() {
        assertThat(MoneyAmounts.currencyCode(" usd ")).isEqualTo("USD");
        assertThatThrownBy(() -> MoneyAmounts.currencyCode("xyz1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MoneyAmounts.currencyCode(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
