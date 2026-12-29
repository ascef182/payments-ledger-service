package com.cazatech.payments.ledger;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerRepository {

    private final JdbcClient jdbc;

    LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void ensureAccount(String code, String currency, AccountType type) {
        jdbc.sql("""
                        INSERT INTO accounts (code, currency, type) VALUES (:code, :currency, :type)
                        ON CONFLICT (code, currency) DO NOTHING""")
                .param("code", code)
                .param("currency", currency)
                .param("type", type.name())
                .update();
    }

    Optional<AccountType> accountType(String code, String currency) {
        return jdbc.sql("SELECT type FROM accounts WHERE code = :code AND currency = :currency")
                .param("code", code)
                .param("currency", currency)
                .query(String.class)
                .optional()
                .map(AccountType::valueOf);
    }

    Optional<UUID> insertEntry(JournalEntryRequest request) {
        return jdbc.sql("""
                        INSERT INTO journal_entries (idempotency_key, description, payment_id, source_event_id, occurred_at)
                        VALUES (:key, :description, :paymentId, :sourceEventId, :occurredAt)
                        ON CONFLICT (idempotency_key) DO NOTHING
                        RETURNING id""")
                .param("key", request.idempotencyKey())
                .param("description", request.description())
                .param("paymentId", request.paymentId())
                .param("sourceEventId", request.sourceEventId())
                .param("occurredAt", request.occurredAt().atOffset(ZoneOffset.UTC))
                .query(UUID.class)
                .optional();
    }

    UUID entryIdByKey(String key) {
        return jdbc.sql("SELECT id FROM journal_entries WHERE idempotency_key = :key")
                .param("key", key)
                .query(UUID.class)
                .single();
    }

    void insertLine(UUID entryId, LedgerLine line) {
        jdbc.sql("""
                        INSERT INTO ledger_lines (entry_id, account_code, currency, direction, amount)
                        VALUES (:entryId, :account, :currency, :direction, :amount)""")
                .param("entryId", entryId)
                .param("account", line.accountCode())
                .param("currency", line.currency())
                .param("direction", line.direction().name())
                .param("amount", line.amount())
                .update();
    }

    /** Fires the deferred "entry is balanced" check now instead of at commit. */
    void checkDeferredConstraintsNow() {
        jdbc.sql("SET CONSTRAINTS ALL IMMEDIATE").update();
        jdbc.sql("SET CONSTRAINTS ALL DEFERRED").update();
    }

    List<AccountBalance> balances() {
        return jdbc.sql("""
                        SELECT a.code, a.currency, a.type,
                               COALESCE(SUM(CASE WHEN l.direction = 'DEBIT' THEN l.amount END), 0)  AS debits,
                               COALESCE(SUM(CASE WHEN l.direction = 'CREDIT' THEN l.amount END), 0) AS credits
                          FROM accounts a
                          LEFT JOIN ledger_lines l ON l.account_code = a.code AND l.currency = a.currency
                         GROUP BY a.code, a.currency, a.type
                         ORDER BY a.code, a.currency""")
                .query((rs, n) -> AccountBalance.of(rs.getString("code"), rs.getString("currency"),
                        AccountType.valueOf(rs.getString("type")), rs.getLong("debits"), rs.getLong("credits")))
                .list();
    }

    List<JournalEntryView> entriesForPayment(UUID paymentId) {
        List<JournalEntryView> entries = jdbc.sql("""
                        SELECT id, idempotency_key, description, payment_id, source_event_id, occurred_at, recorded_at
                          FROM journal_entries WHERE payment_id = :paymentId ORDER BY occurred_at, recorded_at""")
                .param("paymentId", paymentId)
                .query((rs, n) -> new JournalEntryView(
                        rs.getObject("id", UUID.class),
                        rs.getString("idempotency_key"),
                        rs.getString("description"),
                        rs.getObject("payment_id", UUID.class),
                        (Long) rs.getObject("source_event_id"),
                        rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("recorded_at", OffsetDateTime.class).toInstant(),
                        List.of()))
                .list();
        return entries.stream().map(e -> e.withLines(linesFor(e.id()))).toList();
    }

    private List<JournalEntryView.Line> linesFor(UUID entryId) {
        return jdbc.sql("""
                        SELECT account_code, currency, direction, amount
                          FROM ledger_lines WHERE entry_id = :entryId ORDER BY id""")
                .param("entryId", entryId)
                .query((rs, n) -> new JournalEntryView.Line(rs.getString("account_code"), rs.getString("currency"),
                        Direction.valueOf(rs.getString("direction")), rs.getLong("amount")))
                .list();
    }

    List<TrialBalance> trialBalance() {
        return jdbc.sql("""
                        SELECT currency,
                               COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount END), 0)  AS debits,
                               COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount END), 0) AS credits,
                               COUNT(DISTINCT entry_id) AS entries
                          FROM ledger_lines GROUP BY currency ORDER BY currency""")
                .query((rs, n) -> new TrialBalance(rs.getString("currency"), rs.getLong("debits"),
                        rs.getLong("credits"), rs.getLong("entries"), rs.getLong("debits") == rs.getLong("credits")))
                .list();
    }

    public record AccountBalance(String code, String currency, AccountType type, long debits, long credits, long balance) {
        static AccountBalance of(String code, String currency, AccountType type, long debits, long credits) {
            return new AccountBalance(code, currency, type, debits, credits, type.balance(debits, credits));
        }
    }

    public record TrialBalance(String currency, long debits, long credits, long entries, boolean balanced) {
    }

    public record JournalEntryView(UUID id, String idempotencyKey, String description, UUID paymentId, Long sourceEventId,
                            Instant occurredAt, Instant recordedAt, List<Line> lines) {

        JournalEntryView withLines(List<Line> newLines) {
            return new JournalEntryView(id, idempotencyKey, description, paymentId, sourceEventId, occurredAt,
                    recordedAt, newLines);
        }

        public record Line(String account, String currency, Direction direction, long amount) {
        }
    }
}
