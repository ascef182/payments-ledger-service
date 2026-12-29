package com.cazatech.payments.inbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InboxRepository {

    private static final String COLUMNS = """
            id, provider, event_id, event_type, livemode, payload::text AS payload, status,
            attempts, next_attempt_at, last_error, received_at, processed_at""";

    private final JdbcClient jdbc;

    public InboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts the event unless (provider, event_id) already exists. Returns the new id, or empty for a duplicate. */
    public Optional<Long> insertIfAbsent(String provider, String eventId, String eventType,
                                         boolean livemode, String payload) {
        return jdbc.sql("""
                        INSERT INTO inbox_events (provider, event_id, event_type, livemode, payload)
                        VALUES (:provider, :eventId, :eventType, :livemode, CAST(:payload AS jsonb))
                        ON CONFLICT (provider, event_id) DO NOTHING
                        RETURNING id""")
                .param("provider", provider)
                .param("eventId", eventId)
                .param("eventType", eventType)
                .param("livemode", livemode)
                .param("payload", payload)
                .query(Long.class)
                .optional();
    }

    public Optional<Long> findId(String provider, String eventId) {
        return jdbc.sql("SELECT id FROM inbox_events WHERE provider = :provider AND event_id = :eventId")
                .param("provider", provider)
                .param("eventId", eventId)
                .query(Long.class)
                .optional();
    }

    /**
     * Locks the oldest due event. {@code SKIP LOCKED} lets several instances poll the same
     * table at once: each one gets a different row and nobody waits on anybody else.
     */
    public Optional<InboxEvent> claimNextDue(Instant now) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM inbox_events
                        WHERE status IN ('PENDING', 'FAILED') AND next_attempt_at <= :now
                        ORDER BY next_attempt_at, id
                        LIMIT 1
                        FOR UPDATE SKIP LOCKED""")
                .param("now", utc(now))
                .query(InboxRepository::map)
                .optional();
    }

    public Optional<InboxEvent> claimById(long id, Instant now) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM inbox_events
                        WHERE id = :id AND status IN ('PENDING', 'FAILED') AND next_attempt_at <= :now
                        FOR UPDATE SKIP LOCKED""")
                .param("id", id)
                .param("now", utc(now))
                .query(InboxRepository::map)
                .optional();
    }

    public void markDone(long id, InboxStatus status, Instant now) {
        jdbc.sql("""
                        UPDATE inbox_events
                           SET status = :status, processed_at = :now, last_error = NULL
                         WHERE id = :id""")
                .param("status", status.name())
                .param("now", utc(now))
                .param("id", id)
                .update();
    }

    public void recordFailure(long id, int attempts, InboxStatus status, Instant nextAttemptAt, String error) {
        jdbc.sql("""
                        UPDATE inbox_events
                           SET status = :status, attempts = :attempts,
                               next_attempt_at = :next, last_error = :error
                         WHERE id = :id""")
                .param("status", status.name())
                .param("attempts", attempts)
                .param("next", utc(nextAttemptAt))
                .param("error", truncate(error))
                .param("id", id)
                .update();
    }

    /** Puts a DEAD or FAILED event back in the queue with a fresh attempt budget. */
    public boolean requeue(long id, Instant now) {
        return jdbc.sql("""
                        UPDATE inbox_events
                           SET status = 'PENDING', attempts = 0, next_attempt_at = :now
                         WHERE id = :id AND status IN ('DEAD', 'FAILED')""")
                .param("now", utc(now))
                .param("id", id)
                .update() == 1;
    }

    public Optional<InboxEvent> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM inbox_events WHERE id = :id")
                .param("id", id)
                .query(InboxRepository::map)
                .optional();
    }

    public List<InboxEvent> findByStatus(InboxStatus status, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM inbox_events WHERE status = :status ORDER BY id DESC LIMIT :limit")
                .param("status", status.name())
                .param("limit", limit)
                .query(InboxRepository::map)
                .list();
    }

    public Map<InboxStatus, Long> countByStatus() {
        Map<InboxStatus, Long> counts = new EnumMap<>(InboxStatus.class);
        for (InboxStatus s : InboxStatus.values()) {
            counts.put(s, 0L);
        }
        jdbc.sql("SELECT status, count(*) AS n FROM inbox_events GROUP BY status")
                .query((rs, n) -> Map.entry(InboxStatus.valueOf(rs.getString("status")), rs.getLong("n")))
                .list()
                .forEach(e -> counts.put(e.getKey(), e.getValue()));
        return counts;
    }

    private static InboxEvent map(ResultSet rs, int rowNum) throws SQLException {
        return new InboxEvent(
                rs.getLong("id"),
                rs.getString("provider"),
                rs.getString("event_id"),
                rs.getString("event_type"),
                rs.getBoolean("livemode"),
                rs.getString("payload"),
                InboxStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                instant(rs, "next_attempt_at"),
                rs.getString("last_error"),
                instant(rs, "received_at"),
                instant(rs, "processed_at"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= 2000 ? s : s.substring(0, 2000);
    }
}
