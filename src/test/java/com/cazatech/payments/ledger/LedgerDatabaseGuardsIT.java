package com.cazatech.payments.ledger;

import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cazatech.payments.support.IntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

/** The database is the last line of defence: even buggy code cannot write bad books. */
class LedgerDatabaseGuardsIT extends IntegrationTest {

    @Autowired
    TransactionTemplate tx;

    @Autowired
    LedgerService ledger;

    @Test
    void anUnbalancedEntryIsRejectedAtCommit() {
        // Bypasses the application on purpose: raw SQL that leaves an entry off by one cent.
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            jdbc.sql("INSERT INTO accounts (code, currency, type) VALUES ('a', 'USD', 'ASSET'), ('r', 'USD', 'REVENUE')").update();
            var id = jdbc.sql("""
                    INSERT INTO journal_entries (idempotency_key, description, occurred_at)
                    VALUES ('k', 'bad', now()) RETURNING id""").query(java.util.UUID.class).single();
            jdbc.sql("INSERT INTO ledger_lines (entry_id, account_code, currency, direction, amount) VALUES (:id, 'a', 'USD', 'DEBIT', 100)")
                    .param("id", id).update();
            jdbc.sql("INSERT INTO ledger_lines (entry_id, account_code, currency, direction, amount) VALUES (:id, 'r', 'USD', 'CREDIT', 99)")
                    .param("id", id).update();
        })).isInstanceOf(TransactionSystemException.class)
                .rootCause().hasMessageContaining("not balanced");
        assertThat(count("journal_entries")).isZero();
    }

    @Test
    void ledgerRowsCannotBeChangedOrDeleted() throws Exception {
        sendWebhook(paymentSucceeded("evt_1", "pi_1", 1000, "usd", "crm"));

        assertThatThrownBy(() -> jdbc.sql("UPDATE ledger_lines SET amount = 1").update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM ledger_lines").update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("UPDATE journal_entries SET description = 'x'").update())
                .hasMessageContaining("append-only");
        assertThat(count("ledger_lines")).isEqualTo(2);
    }

    @Test
    void postingIsIdempotentByKey() {
        var request = new JournalEntryRequest("manual:1", "test", null, null, Instant.now(), List.of(
                LedgerLine.debit("assets:test", AccountType.ASSET, "EUR", 500),
                LedgerLine.credit("revenue:test", AccountType.REVENUE, "EUR", 500)));
        var first = tx.execute(s -> ledger.post(request));
        var second = tx.execute(s -> ledger.post(request));

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.entryId()).isEqualTo(first.entryId());
        assertThat(count("ledger_lines")).isEqualTo(2);
    }

    @Test
    void anAccountKeepsItsType() {
        tx.executeWithoutResult(s -> ledger.post(new JournalEntryRequest("t:1", "x", null, null, Instant.now(), List.of(
                LedgerLine.debit("acct", AccountType.ASSET, "USD", 1),
                LedgerLine.credit("rev", AccountType.REVENUE, "USD", 1)))));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> ledger.post(new JournalEntryRequest("t:2", "x", null, null,
                Instant.now(), List.of(
                        LedgerLine.debit("acct", AccountType.EXPENSE, "USD", 1),
                        LedgerLine.credit("rev", AccountType.REVENUE, "USD", 1))))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void postingOutsideATransactionIsRefused() {
        var request = new JournalEntryRequest("manual:2", "test", null, null, Instant.now(), List.of(
                LedgerLine.debit("assets:test", AccountType.ASSET, "EUR", 500),
                LedgerLine.credit("revenue:test", AccountType.REVENUE, "EUR", 500)));
        assertThatThrownBy(() -> ledger.post(request))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }
}
