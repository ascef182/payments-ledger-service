package com.cazatech.payments.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.cazatech.payments.ai.ExplanationFacts.InboxEventFact;
import com.cazatech.payments.reconciliation.ReconciliationItem;
import com.cazatech.payments.reconciliation.ReconciliationStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ExplanationFactsBuilderTest {

    private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Instant FROM = Instant.parse("2020-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2020-01-31T23:59:59Z");

    @Test
    void computesDeltasOnlyWhenBothSidesExist() {
        ReconciliationItem item = item(2500L, 0L, 3000L, 0L);
        ExplanationFacts facts = ExplanationFactsBuilder.build(RUN, FROM, TO, item, List.of());

        assertThat(facts.chargedDelta()).isEqualTo(-500L);
        assertThat(facts.refundedDelta()).isEqualTo(0L);
        assertThat(facts.customerCurrency()).isEqualTo("USD");
        assertThat(facts.reportPeriodFrom()).isEqualTo(FROM);
        assertThat(facts.reportPeriodTo()).isEqualTo(TO);
    }

    @Test
    void aMissingSideHasNoDelta() {
        ReconciliationItem missingInLedger = item(900L, 0L, null, null);
        ExplanationFacts facts = ExplanationFactsBuilder.build(RUN, FROM, TO, missingInLedger, List.of());

        assertThat(facts.chargedDelta()).isNull();
        assertThat(facts.refundedDelta()).isNull();
        assertThat(facts.ledgerCharged()).isNull();
    }

    @Test
    void carriesTheSettlementAmountsSeparately() {
        ReconciliationItem item = new ReconciliationItem("pi_1", "USD", ReconciliationStatus.MATCHED, 2000L, 0L,
                2000L, 0L, null, 7L, "BRL", 11358L, 719L);
        ExplanationFacts facts = ExplanationFactsBuilder.build(RUN, FROM, TO, item, List.of());

        assertThat(facts.itemId()).isEqualTo(7L);
        assertThat(facts.settlementCurrency()).isEqualTo("BRL");
        assertThat(facts.settlementGross()).isEqualTo(11358L);
        assertThat(facts.settlementFee()).isEqualTo(719L);
    }

    @Test
    void cutsLongErrorsAndKeepsShortOnesWhole() {
        String longError = "x".repeat(ExplanationFactsBuilder.MAX_LAST_ERROR + 50);
        InboxEventFact long1 = event(longError);
        InboxEventFact short1 = event("boom");

        List<InboxEventFact> cut = ExplanationFactsBuilder.build(RUN, FROM, TO,
                item(1L, 0L, 1L, 0L), List.of(long1, short1)).inboxEvents();

        assertThat(cut.get(0).lastError()).hasSize(ExplanationFactsBuilder.MAX_LAST_ERROR + 3).endsWith("...");
        assertThat(cut.get(1).lastError()).isEqualTo("boom");
    }

    private static ReconciliationItem item(Long providerCharged, Long providerRefunded, Long ledgerCharged,
                                           Long ledgerRefunded) {
        return new ReconciliationItem("pi_1", "USD", ReconciliationStatus.AMOUNT_MISMATCH, providerCharged,
                providerRefunded, ledgerCharged, ledgerRefunded, "charged: provider 2500, ledger 3000",
                42L, null, null, null);
    }

    private static InboxEventFact event(String lastError) {
        return new InboxEventFact("evt_1", "payment_intent.succeeded", false, "DEAD", 3, lastError,
                FROM, null);
    }
}
