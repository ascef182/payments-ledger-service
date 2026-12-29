package com.cazatech.payments.ledger;

import static com.cazatech.payments.ledger.AccountType.ASSET;
import static com.cazatech.payments.ledger.AccountType.REVENUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class JournalEntryRequestTest {

    private static JournalEntryRequest entry(List<LedgerLine> lines) {
        return new JournalEntryRequest("key", "test", null, null, Instant.EPOCH, lines);
    }

    @Test
    void acceptsABalancedEntry() {
        assertThatCode(() -> entry(List.of(
                LedgerLine.debit("assets:x", ASSET, "USD", 1000),
                LedgerLine.credit("revenue:x", REVENUE, "USD", 600),
                LedgerLine.credit("revenue:y", REVENUE, "USD", 400)))).doesNotThrowAnyException();
    }

    @Test
    void rejectsAnUnbalancedEntry() {
        assertThatThrownBy(() -> entry(List.of(
                LedgerLine.debit("assets:x", ASSET, "USD", 1000),
                LedgerLine.credit("revenue:x", REVENUE, "USD", 999))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not balanced");
    }

    @Test
    void balancesEachCurrencySeparately() {
        assertThatThrownBy(() -> entry(List.of(
                LedgerLine.debit("assets:x", ASSET, "USD", 1000),
                LedgerLine.credit("revenue:x", REVENUE, "BRL", 1000))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void needsAtLeastTwoLines() {
        assertThatThrownBy(() -> entry(List.of(LedgerLine.debit("assets:x", ASSET, "USD", 1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void linesMustBePositive() {
        assertThatThrownBy(() -> LedgerLine.debit("assets:x", ASSET, "USD", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LedgerLine.debit("assets:x", ASSET, "USD", -5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LedgerLine.debit(" ", ASSET, "USD", 5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresAnIdempotencyKey() {
        assertThatThrownBy(() -> new JournalEntryRequest(" ", "x", null, null, Instant.EPOCH, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void accountTypesReportBalancesFromTheirNormalSide() {
        assertThat(ASSET.balance(1000, 300)).isEqualTo(700);
        assertThat(REVENUE.balance(300, 1000)).isEqualTo(700);
        assertThat(AccountType.CONTRA_REVENUE.normalSide()).isEqualTo(Direction.DEBIT);
    }
}
