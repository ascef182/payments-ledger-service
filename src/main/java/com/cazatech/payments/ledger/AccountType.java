package com.cazatech.payments.ledger;

/**
 * Each account type has a "normal" side: the side that increases it. A debit increases an
 * asset (money we hold), a credit increases revenue (money we earned).
 */
public enum AccountType {
    ASSET(Direction.DEBIT),
    EXPENSE(Direction.DEBIT),
    CONTRA_REVENUE(Direction.DEBIT),
    LIABILITY(Direction.CREDIT),
    REVENUE(Direction.CREDIT);

    private final Direction normalSide;

    AccountType(Direction normalSide) {
        this.normalSide = normalSide;
    }

    public Direction normalSide() {
        return normalSide;
    }

    /** Balance seen from the account's normal side: positive means "the account holds money". */
    public long balance(long debits, long credits) {
        return normalSide == Direction.DEBIT ? debits - credits : credits - debits;
    }
}
