package com.cazatech.payments.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Locale;

/**
 * Money is stored as a {@code long} in the currency's minor unit (cents for USD/BRL/EUR,
 * whole yen for JPY). Floating point is never used for money.
 */
public final class MoneyAmounts {

    private MoneyAmounts() {
    }

    /** Normalizes and validates an ISO 4217 code, e.g. {@code "usd"} becomes {@code "USD"}. */
    public static String currencyCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("currency is missing");
        }
        String code = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return Currency.getInstance(code).getCurrencyCode();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown currency: " + raw, e);
        }
    }

    /** Converts a decimal amount in major units ("12.34") to minor units (1234), rejecting extra precision. */
    public static long toMinorUnits(String decimal, String currency) {
        if (decimal == null || decimal.isBlank()) {
            return 0L;
        }
        int digits = Math.max(0, Currency.getInstance(currencyCode(currency)).getDefaultFractionDigits());
        BigDecimal value = new BigDecimal(decimal.trim().replace(",", ""));
        try {
            return value.setScale(digits, RoundingMode.UNNECESSARY).movePointRight(digits).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(
                    "amount " + decimal + " has more precision than " + currency + " allows", e);
        }
    }
}
