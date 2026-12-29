package com.cazatech.payments.reconciliation;

import java.time.Instant;

/**
 * One row of the provider's balance report, with amounts already in minor units.
 *
 * <p>{@code gross}, {@code fee} and {@code net} are in the settlement currency (the currency the
 * Stripe balance is held in). {@code customerAmount} and {@code customerCurrency} are in the
 * currency the customer paid, which is the currency the ledger stores. When the report has no
 * customer-facing columns they equal the settlement values.
 */
public record ProviderTransaction(
        String id,
        String category,
        String currency,
        long gross,
        long fee,
        String paymentIntentId,
        Instant createdAt,
        long customerAmount,
        String customerCurrency) {

    /** A row whose customer-facing amount is the settlement amount. */
    public ProviderTransaction(String id, String category, String currency, long gross, long fee,
                               String paymentIntentId, Instant createdAt) {
        this(id, category, currency, gross, fee, paymentIntentId, createdAt, gross, currency);
    }
}
