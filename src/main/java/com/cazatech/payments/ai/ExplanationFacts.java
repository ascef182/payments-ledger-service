package com.cazatech.payments.ai;

import com.cazatech.payments.reconciliation.ReconciliationStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Everything the model is allowed to know about one reconciliation item. Only ids, amounts,
 * currencies, statuses and timestamps: no names, emails or card data. The explanation endpoint
 * returns these facts next to the explanation so an operator can check it against them.
 *
 * <p>Provider amounts ({@code providerCharged}, {@code providerRefunded}) and the deltas are in
 * {@code customerCurrency}, the currency the customer paid. {@code settlement*} are in the currency
 * the Stripe balance is held in.
 */
public record ExplanationFacts(
        UUID runId,
        Instant reportPeriodFrom,
        Instant reportPeriodTo,
        long itemId,
        String paymentIntentId,
        ReconciliationStatus status,
        String customerCurrency,
        Long ledgerCharged,
        Long ledgerRefunded,
        Long providerCharged,
        Long providerRefunded,
        Long chargedDelta,
        Long refundedDelta,
        String settlementCurrency,
        Long settlementGross,
        Long settlementFee,
        String comparisonDetail,
        List<InboxEventFact> inboxEvents) {

    /** One inbox event for the same payment intent, with its processing state. */
    public record InboxEventFact(
            String eventId,
            String eventType,
            boolean livemode,
            String status,
            int attempts,
            String lastError,
            Instant receivedAt,
            Instant processedAt) {
    }
}
