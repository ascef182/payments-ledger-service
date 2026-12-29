package com.cazatech.payments.reconciliation;

import com.cazatech.payments.payment.Payment;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure comparison logic, kept free of I/O so it is easy to unit test.
 *
 * <p>For each payment intent in the report we add up the {@code charge} rows (money in) and
 * the {@code refund} rows (money out) and compare them with what the ledger recorded for the
 * same payment. Amounts are compared in the currency the customer paid, which is the currency
 * the ledger stores; settlement-currency totals are kept separately in the report.
 */
final class ReconciliationMatcher {

    private ReconciliationMatcher() {
    }

    static List<ReconciliationItem> match(Collection<ProviderTransaction> rows,
                                          Map<String, Payment> ledgerByPaymentIntent,
                                          Collection<Payment> ledgerInPeriod) {
        Map<String, Aggregate> provider = new LinkedHashMap<>();
        for (ProviderTransaction row : rows) {
            if (row.paymentIntentId() == null) {
                continue;
            }
            Aggregate agg = provider.computeIfAbsent(row.paymentIntentId(), k -> new Aggregate(row.customerCurrency()));
            agg.addSettlement(row);
            switch (row.category()) {
                case "charge", "payment" -> agg.charged += row.customerAmount();
                // Refund rows are negative in the report, but the sign is not relied on: the amount is
                // what the customer got back, so its magnitude is what counts.
                case "refund", "payment_refund" -> agg.refunded += Math.abs(row.customerAmount());
                default -> { }
            }
            if (!agg.currency.equals(row.customerCurrency())) {
                agg.mixedCurrency = true;
            }
        }

        List<ReconciliationItem> items = new ArrayList<>();
        provider.forEach((pi, agg) -> items.add(compare(pi, agg, ledgerByPaymentIntent.get(pi))));

        for (Payment payment : ledgerInPeriod) {
            if (!provider.containsKey(payment.providerPaymentId())) {
                items.add(new ReconciliationItem(payment.providerPaymentId(), payment.currency(),
                        ReconciliationStatus.MISSING_AT_PROVIDER, null, null, payment.amount(),
                        payment.refundedAmount(), "recorded in the ledger but not in the provider report",
                        null, null, null, null));
            }
        }
        items.sort(Comparator.comparing(ReconciliationItem::status).thenComparing(ReconciliationItem::providerPaymentId));
        return items;
    }

    private static ReconciliationItem compare(String pi, Aggregate agg, Payment payment) {
        if (payment == null) {
            return new ReconciliationItem(pi, agg.currency, ReconciliationStatus.MISSING_IN_LEDGER,
                    agg.charged, agg.refunded, null, null, "in the provider report but not in the ledger",
                    null, agg.settlementCurrency(), agg.settlementGross(), agg.settlementFee());
        }
        List<String> problems = new ArrayList<>();
        if (agg.mixedCurrency || !agg.currency.equals(payment.currency())) {
            problems.add("currency: provider " + agg.currency + ", ledger " + payment.currency());
        }
        if (agg.charged != payment.amount()) {
            problems.add("charged: provider " + agg.charged + ", ledger " + payment.amount());
        }
        if (agg.refunded != payment.refundedAmount()) {
            problems.add("refunded: provider " + agg.refunded + ", ledger " + payment.refundedAmount());
        }
        ReconciliationStatus status = problems.isEmpty() ? ReconciliationStatus.MATCHED : ReconciliationStatus.AMOUNT_MISMATCH;
        return new ReconciliationItem(pi, payment.currency(), status, agg.charged, agg.refunded,
                payment.amount(), payment.refundedAmount(), problems.isEmpty() ? null : String.join("; ", problems),
                null, agg.settlementCurrency(), agg.settlementGross(), agg.settlementFee());
    }

    private static final class Aggregate {
        final String currency;
        long charged;
        long refunded;
        boolean mixedCurrency;
        private String settlement;
        private long settlementGross;
        private long settlementFee;
        private boolean mixedSettlement;

        Aggregate(String currency) {
            this.currency = currency;
        }

        void addSettlement(ProviderTransaction row) {
            if (settlement == null) {
                settlement = row.currency();
            } else if (!settlement.equals(row.currency())) {
                mixedSettlement = true;
            }
            settlementGross += row.gross();
            settlementFee += row.fee();
        }

        /** Null when the rows of this payment intent mix settlement currencies, which is not reported as a number. */
        String settlementCurrency() {
            return mixedSettlement ? null : settlement;
        }

        Long settlementGross() {
            return mixedSettlement ? null : settlementGross;
        }

        Long settlementFee() {
            return mixedSettlement ? null : settlementFee;
        }
    }
}
