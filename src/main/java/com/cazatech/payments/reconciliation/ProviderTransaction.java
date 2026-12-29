package com.cazatech.payments.reconciliation;

import java.time.Instant;

/** One row of the provider's balance report, with amounts already in minor units. */
public record ProviderTransaction(
        String id,
        String category,
        String currency,
        long gross,
        long fee,
        String paymentIntentId,
        Instant createdAt) {
}
