package com.cazatech.payments.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;

import com.cazatech.payments.payment.Payment;
import com.cazatech.payments.payment.PaymentStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReconciliationMatcherTest {

    private static Payment payment(String pi, long amount, long refunded) {
        return new Payment(UUID.randomUUID(), "stripe", pi, null, "bladiq", "USD", amount, refunded,
                PaymentStatus.SUCCEEDED, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH);
    }

    private static ProviderTransaction row(String pi, String category, long gross) {
        return new ProviderTransaction("txn_" + pi + category, category, "USD", gross, 0, pi, Instant.EPOCH);
    }

    @Test
    void classifiesEveryCase() {
        var matched = payment("pi_ok", 5000, 2000);
        var wrongAmount = payment("pi_diff", 5000, 0);
        var onlyInLedger = payment("pi_ledger_only", 700, 0);

        var items = ReconciliationMatcher.match(
                List.of(row("pi_ok", "charge", 5000), row("pi_ok", "refund", -2000),
                        row("pi_diff", "charge", 4500),
                        row("pi_provider_only", "charge", 900),
                        new ProviderTransaction("txn_payout", "payout", "USD", -9000, 0, null, Instant.EPOCH)),
                Map.of("pi_ok", matched, "pi_diff", wrongAmount),
                List.of(matched, wrongAmount, onlyInLedger));

        assertThat(items).extracting(ReconciliationItem::providerPaymentId, ReconciliationItem::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("pi_ok", ReconciliationStatus.MATCHED),
                        org.assertj.core.groups.Tuple.tuple("pi_diff", ReconciliationStatus.AMOUNT_MISMATCH),
                        org.assertj.core.groups.Tuple.tuple("pi_provider_only", ReconciliationStatus.MISSING_IN_LEDGER),
                        org.assertj.core.groups.Tuple.tuple("pi_ledger_only", ReconciliationStatus.MISSING_AT_PROVIDER));
        assertThat(items.get(1).detail()).contains("charged: provider 4500, ledger 5000");
    }

    @Test
    void flagsACurrencyDifference() {
        var p = payment("pi_1", 1000, 0);
        var items = ReconciliationMatcher.match(
                List.of(new ProviderTransaction("t", "charge", "EUR", 1000, 0, "pi_1", Instant.EPOCH)),
                Map.of("pi_1", p), List.of());
        assertThat(items.getFirst().status()).isEqualTo(ReconciliationStatus.AMOUNT_MISMATCH);
        assertThat(items.getFirst().detail()).contains("currency");
    }

    @Test
    void matchesAUsdPaymentSettledInBrl() {
        var p = payment("pi_usd_brl", 2000, 800);
        var items = ReconciliationMatcher.match(
                List.of(new ProviderTransaction("t1", "charge", "BRL", 11358, 719, "pi_usd_brl", Instant.EPOCH, 2000, "USD"),
                        new ProviderTransaction("t2", "refund", "BRL", -45430, 0, "pi_usd_brl", Instant.EPOCH, -800, "USD")),
                Map.of("pi_usd_brl", p), List.of(p));
        assertThat(items.getFirst().status()).isEqualTo(ReconciliationStatus.MATCHED);
        assertThat(items.getFirst().currency()).isEqualTo("USD");
    }

    @Test
    void refundMagnitudeDoesNotDependOnTheSign() {
        var p = payment("pi_sign", 5000, 2000);
        var positive = ReconciliationMatcher.match(
                List.of(row("pi_sign", "charge", 5000), row("pi_sign", "refund", 2000)),
                Map.of("pi_sign", p), List.of(p));
        assertThat(positive.getFirst().status()).isEqualTo(ReconciliationStatus.MATCHED);
    }

    @Test
    void comparesInTheCustomerCurrencyNotTheSettlement() {
        var p = payment("pi_brl_fee", 5000, 0);
        var items = ReconciliationMatcher.match(
                List.of(new ProviderTransaction("t", "charge", "BRL", 27000, 1200, "pi_brl_fee", Instant.EPOCH, 5000, "USD")),
                Map.of("pi_brl_fee", p), List.of(p));
        assertThat(items.getFirst().status()).isEqualTo(ReconciliationStatus.MATCHED);
    }
}
