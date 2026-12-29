package com.cazatech.payments.reconciliation;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A stored reconciliation run. {@code totals} are the provider's gross, fee and net per currency
 * in the settlement currency; {@code totalsBasis} names that currency basis. Item amounts are in
 * the currency the customer paid.
 */
public record ReconciliationReport(
        UUID id,
        String fileName,
        Instant periodFrom,
        Instant periodTo,
        int providerRows,
        Map<ReconciliationStatus, Integer> counts,
        Map<String, CurrencyTotals> totals,
        String totalsBasis,
        List<ReconciliationItem> items,
        Instant createdAt) {

    /** The currency basis of {@code totals}: the balance is held in the settlement currency. */
    public static final String TOTALS_BASIS = "settlement";

    /** What the provider reported for one currency, in minor units. */
    public record CurrencyTotals(long gross, long fees, long net) {
    }
}
