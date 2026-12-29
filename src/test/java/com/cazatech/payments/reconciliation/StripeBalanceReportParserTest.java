package com.cazatech.payments.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class StripeBalanceReportParserTest {

    private final StripeBalanceReportParser parser = new StripeBalanceReportParser();

    private List<ProviderTransaction> parse(String csv) {
        return parser.parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void readsRowsByHeaderNameAndConvertsAmounts() {
        var rows = parse("""
                \uFEFFcreated_utc,balance_transaction_id,currency,gross,fee,net,reporting_category,payment_intent_id,description
                2026-12-01 10:00:00,txn_1,usd,50.00,1.75,48.25,charge,pi_1,"Order 1, gift"
                2026-12-02 11:30:00,txn_2,usd,-20.00,0.00,-20.00,refund,pi_1,
                2026-12-03 09:00:00,txn_3,usd,-100.00,0,-100.00,payout,,
                """);
        assertThat(rows).hasSize(3);
        assertThat(rows.getFirst()).isEqualTo(new ProviderTransaction("txn_1", "charge", "USD", 5000, 175, "pi_1",
                Instant.parse("2026-12-01T10:00:00Z")));
        assertThat(rows.get(1).gross()).isEqualTo(-2000);
        assertThat(rows.get(2).paymentIntentId()).isNull();
    }

    @Test
    void reportsMissingColumns() {
        assertThatThrownBy(() -> parse("balance_transaction_id,currency\ntxn_1,usd\n"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gross")
                .hasMessageContaining("payment_intent_id");
    }

    @Test
    void pointsAtTheBadLine() {
        assertThatThrownBy(() -> parse("""
                balance_transaction_id,currency,gross,reporting_category,payment_intent_id
                txn_1,usd,10.00,charge,pi_1
                txn_2,usd,10.001,charge,pi_2
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("line 3");
    }

    @Test
    void rejectsAnEmptyFile() {
        assertThatThrownBy(() -> parse("")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void splitsQuotedCsvFields() {
        assertThat(StripeBalanceReportParser.splitCsvLine("a,\"b,c\",\"say \"\"hi\"\"\",")).containsExactly("a", "b,c", "say \"hi\"", "");
    }

    @Test
    void acceptsIsoDates() {
        var rows = parse("""
                balance_transaction_id,currency,gross,reporting_category,payment_intent_id,created_utc
                txn_1,eur,10.00,charge,pi_1,2026-12-01T10:00:00Z
                """);
        assertThat(rows.getFirst().createdAt()).isEqualTo(Instant.parse("2026-12-01T10:00:00Z"));
    }

    @Test
    void keepsTheCustomerCurrencyWhenTheReportHasIt() {
        var rows = parse("""
                balance_transaction_id,currency,gross,fee,reporting_category,payment_intent_id,customer_facing_amount,customer_facing_currency
                txn_1,brl,113.58,7.19,charge,pi_usd,20.00,usd
                txn_2,brl,-45.43,0.00,refund,pi_usd,-8.00,usd
                """);
        assertThat(rows.get(0).currency()).isEqualTo("BRL");
        assertThat(rows.get(0).gross()).isEqualTo(11358);
        assertThat(rows.get(0).customerCurrency()).isEqualTo("USD");
        assertThat(rows.get(0).customerAmount()).isEqualTo(2000);
        assertThat(rows.get(1).customerAmount()).isEqualTo(-800);
    }

    @Test
    void fallsBackToTheSettlementColumnsWithoutCustomerColumns() {
        var row = parse("""
                balance_transaction_id,currency,gross,fee,reporting_category,payment_intent_id
                txn_1,usd,50.00,1.75,charge,pi_1
                """).getFirst();
        assertThat(row.customerCurrency()).isEqualTo("USD");
        assertThat(row.customerAmount()).isEqualTo(5000);
    }

    @Test
    void fallsBackPerRowWhenTheCustomerCellIsEmpty() {
        var row = parse("""
                balance_transaction_id,currency,gross,fee,reporting_category,payment_intent_id,customer_facing_amount,customer_facing_currency
                txn_1,usd,50.00,1.75,charge,pi_1,,
                """).getFirst();
        assertThat(row.customerCurrency()).isEqualTo("USD");
        assertThat(row.customerAmount()).isEqualTo(5000);
    }

    @Test
    void requiresTheCustomerAmountForARowPaidInAnotherCurrency() {
        assertThatThrownBy(() -> parse("""
                balance_transaction_id,currency,gross,fee,reporting_category,payment_intent_id,customer_facing_currency
                txn_1,brl,113.58,7.19,charge,pi_1,usd
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("customer_facing_amount is required");
    }
}
