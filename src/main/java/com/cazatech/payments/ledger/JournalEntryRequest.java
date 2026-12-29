package com.cazatech.payments.ledger;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A request to record one business event in the ledger.
 *
 * @param idempotencyKey a key derived from the business fact (not from the delivery), so the
 *                       same fact is never recorded twice even if it arrives in two different events
 */
public record JournalEntryRequest(
        String idempotencyKey,
        String description,
        UUID paymentId,
        Long sourceEventId,
        Instant occurredAt,
        List<LedgerLine> lines) {

    public JournalEntryRequest {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotency key is required");
        }
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt is required");
        }
        lines = List.copyOf(lines);
        assertBalanced(lines);
    }

    /** Double-entry rule: at least two lines, and per currency the debits equal the credits. */
    static void assertBalanced(List<LedgerLine> lines) {
        if (lines.size() < 2) {
            throw new IllegalArgumentException("a journal entry needs at least two lines");
        }
        Map<String, Long> net = new HashMap<>();
        for (LedgerLine line : lines) {
            long signed = line.direction() == Direction.DEBIT ? line.amount() : -line.amount();
            net.merge(line.currency(), signed, Math::addExact);
        }
        net.forEach((currency, sum) -> {
            if (sum != 0) {
                throw new IllegalArgumentException("journal entry is not balanced in " + currency + " (off by " + sum + ")");
            }
        });
    }
}
