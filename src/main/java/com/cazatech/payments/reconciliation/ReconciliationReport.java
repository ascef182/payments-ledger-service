package com.cazatech.payments.reconciliation;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ReconciliationReport(
        UUID id,
        String fileName,
        Instant periodFrom,
        Instant periodTo,
        int providerRows,
        Map<ReconciliationStatus, Integer> counts,
        Map<String, CurrencyTotals> totals,
        List<ReconciliationItem> items,
        Instant createdAt) {

    /** What the provider reported for one currency, in minor units. */
    public record CurrencyTotals(long gross, long fees, long net) {
    }
}
