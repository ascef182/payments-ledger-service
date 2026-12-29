package com.cazatech.payments.ai;

import com.cazatech.payments.ai.ExplanationFacts.InboxEventFact;
import com.cazatech.payments.reconciliation.ReconciliationItem;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Collects the facts for one item. Pure: no I/O, so it is unit tested directly. */
final class ExplanationFactsBuilder {

    /** Longer error text is cut here; the full text stays in the inbox. */
    static final int MAX_LAST_ERROR = 200;

    private ExplanationFactsBuilder() {
    }

    static ExplanationFacts build(UUID runId, Instant periodFrom, Instant periodTo, ReconciliationItem item,
                                  List<InboxEventFact> inboxEvents) {
        return new ExplanationFacts(
                runId,
                periodFrom,
                periodTo,
                item.id(),
                item.providerPaymentId(),
                item.status(),
                item.currency(),
                item.ledgerCharged(),
                item.ledgerRefunded(),
                item.providerCharged(),
                item.providerRefunded(),
                delta(item.providerCharged(), item.ledgerCharged()),
                delta(item.providerRefunded(), item.ledgerRefunded()),
                item.settlementCurrency(),
                item.settlementGross(),
                item.settlementFee(),
                item.detail(),
                inboxEvents.stream().map(ExplanationFactsBuilder::truncateError).toList());
    }

    /** Provider minus ledger, or null when either side is missing (the item is then not comparable). */
    static Long delta(Long provider, Long ledger) {
        return provider == null || ledger == null ? null : provider - ledger;
    }

    private static InboxEventFact truncateError(InboxEventFact event) {
        String error = event.lastError();
        if (error != null && error.length() > MAX_LAST_ERROR) {
            error = error.substring(0, MAX_LAST_ERROR) + "...";
        }
        return new InboxEventFact(event.eventId(), event.eventType(), event.livemode(), event.status(),
                event.attempts(), error, event.receivedAt(), event.processedAt());
    }
}
