package com.cazatech.payments.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.cazatech.payments.webhook.StripeSignatureVerifier;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for tests that run the whole application against a real PostgreSQL in Docker.
 * One container is shared by all test classes; every test starts from empty tables.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

    public static final String SECRET = "whsec_test_primary";
    public static final String READ_KEY = "test-read-key";
    public static final String ADMIN_KEY = "test-admin-key";
    public static final String EXPLAIN_KEY = "test-explain-key";

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcClient jdbc;

    @BeforeEach
    void cleanDatabase() {
        // TRUNCATE does not fire the row-level append-only triggers, which is what we want in tests.
        jdbc.sql("""
                TRUNCATE reconciliation_explanations, reconciliation_items, reconciliation_runs, ledger_lines,
                         journal_entries,
                         accounts, payments, inbox_events RESTART IDENTITY CASCADE""").update();
    }

    protected ResultActions sendWebhook(String payload) throws Exception {
        return sendWebhook(payload, StripeSignatureVerifier.sign(payload, SECRET, Instant.now().getEpochSecond()));
    }

    protected ResultActions sendWebhook(String payload, String signature) throws Exception {
        var request = post("/webhooks/stripe").contentType(MediaType.APPLICATION_JSON).content(payload);
        if (signature != null) {
            request.header("Stripe-Signature", signature);
        }
        return mvc.perform(request);
    }

    protected long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    protected long balance(String account) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(CASE WHEN l.direction = 'DEBIT' THEN l.amount ELSE -l.amount END), 0)
                  FROM ledger_lines l WHERE l.account_code = :account""")
                .param("account", account)
                .query(Long.class)
                .single();
    }

    protected String inboxStatus(String eventId) {
        return jdbc.sql("SELECT status FROM inbox_events WHERE event_id = :id").param("id", eventId)
                .query(String.class).single();
    }
}
