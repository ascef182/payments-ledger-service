package com.cazatech.payments.ledger;

import com.cazatech.payments.common.MoneyAmounts;

/** One side of a journal entry. The amount is in minor units and always positive. */
public record LedgerLine(String accountCode, AccountType accountType, String currency, Direction direction, long amount) {

    public LedgerLine {
        if (accountCode == null || accountCode.isBlank()) {
            throw new IllegalArgumentException("account code is required");
        }
        if (accountType == null || direction == null) {
            throw new IllegalArgumentException("account type and direction are required");
        }
        if (amount <= 0) {
            throw new IllegalArgumentException("ledger amounts must be positive, got " + amount);
        }
        currency = MoneyAmounts.currencyCode(currency);
    }

    public static LedgerLine debit(String account, AccountType type, String currency, long amount) {
        return new LedgerLine(account, type, currency, Direction.DEBIT, amount);
    }

    public static LedgerLine credit(String account, AccountType type, String currency, long amount) {
        return new LedgerLine(account, type, currency, Direction.CREDIT, amount);
    }
}
