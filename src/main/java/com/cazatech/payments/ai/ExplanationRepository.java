package com.cazatech.payments.ai;

import com.cazatech.payments.ai.ExplanationFacts.InboxEventFact;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ExplanationRepository {

    /** A cached, accepted answer. {@code responseJson} is the {@link Explanation} as stored. */
    record Stored(String responseJson, int inputTokens, int outputTokens, Instant createdAt) {
    }

    private final JdbcClient jdbc;

    ExplanationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Stored> findAccepted(long itemId, String model, String factsHash) {
        return jdbc.sql("""
                        SELECT response::text AS response, input_tokens, output_tokens, created_at
                          FROM reconciliation_explanations
                         WHERE item_id = :itemId AND model = :model AND facts_hash = :hash AND outcome = 'ACCEPTED'""")
                .param("itemId", itemId)
                .param("model", model)
                .param("hash", factsHash)
                .query((rs, n) -> new Stored(rs.getString("response"), rs.getInt("input_tokens"),
                        rs.getInt("output_tokens"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /** Every paid call since the given instant, accepted or rejected. Cache hits are not paid calls. */
    long countPaidCallsSince(Instant since) {
        return jdbc.sql("SELECT count(*) FROM reconciliation_explanations WHERE created_at >= :since")
                .param("since", since.atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .single();
    }

    void saveAccepted(long itemId, String model, String factsHash, String responseJson, int inputTokens,
                      int outputTokens) {
        jdbc.sql("""
                        INSERT INTO reconciliation_explanations (item_id, model, facts_hash, outcome, response,
                                                                 input_tokens, output_tokens)
                        VALUES (:itemId, :model, :hash, 'ACCEPTED', CAST(:response AS jsonb), :in, :out)
                        ON CONFLICT (item_id, model, facts_hash) WHERE outcome = 'ACCEPTED' DO NOTHING""")
                .param("itemId", itemId)
                .param("model", model)
                .param("hash", factsHash)
                .param("response", responseJson)
                .param("in", inputTokens)
                .param("out", outputTokens)
                .update();
    }

    void saveRejected(long itemId, String model, String factsHash, String reason, int inputTokens,
                      int outputTokens) {
        jdbc.sql("""
                        INSERT INTO reconciliation_explanations (item_id, model, facts_hash, outcome, rejection_reason,
                                                                 input_tokens, output_tokens)
                        VALUES (:itemId, :model, :hash, 'REJECTED', :reason, :in, :out)""")
                .param("itemId", itemId)
                .param("model", model)
                .param("hash", factsHash)
                .param("reason", reason)
                .param("in", inputTokens)
                .param("out", outputTokens)
                .update();
    }

    /** Inbox events whose payload names this payment intent: payment_intent.* objects, or charge.* objects. */
    List<InboxEventFact> inboxEventsFor(String paymentIntentId) {
        return jdbc.sql("""
                        SELECT event_id, event_type, livemode, status, attempts, last_error, received_at, processed_at
                          FROM inbox_events
                         WHERE provider = 'stripe'
                           AND (payload #>> '{data,object,id}' = :pi OR payload #>> '{data,object,payment_intent}' = :pi)
                         ORDER BY received_at, id""")
                .param("pi", paymentIntentId)
                .query((rs, n) -> new InboxEventFact(
                        rs.getString("event_id"),
                        rs.getString("event_type"),
                        rs.getBoolean("livemode"),
                        rs.getString("status"),
                        rs.getInt("attempts"),
                        rs.getString("last_error"),
                        rs.getObject("received_at", OffsetDateTime.class).toInstant(),
                        instant(rs.getObject("processed_at", OffsetDateTime.class))))
                .list();
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
