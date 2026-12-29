package com.cazatech.payments.ledger;

/** The chart of accounts. Product-specific accounts are suffixed with the product name. */
public final class Accounts {

    /** Money Stripe holds for us before it is paid out to the bank. */
    public static final String STRIPE_BALANCE = "assets:stripe:balance";

    private Accounts() {
    }

    public static String revenue(String product) {
        return "revenue:" + product;
    }

    /** Refunds reduce revenue, but are kept apart so we can see how much was refunded. */
    public static String refunds(String product) {
        return "contra-revenue:refunds:" + product;
    }
}
