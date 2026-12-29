package com.cazatech.payments.ai;

import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cazatech.payments.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Checks the exact request the real Anthropic client sends, against a local stub server (no network).
 * Opus 5.6 rejects sampling parameters and a thinking budget with a 400, so none of them may appear.
 */
@TestPropertySource(properties = {"app.ai.enabled=true"})
class AnthropicRequestIT extends IntegrationTest {

    private static final CopyOnWriteArrayList<String> BODIES = new CopyOnWriteArrayList<>();
    private static final HttpServer SERVER = startStub();

    @BeforeAll
    static void clearBodies() {
        BODIES.clear();
    }

    @AfterAll
    static void stopStub() {
        SERVER.stop(0);
    }

    @DynamicPropertySource
    static void pointTheClientAtTheStub(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.anthropic.base-url", () -> "http://localhost:" + SERVER.getAddress().getPort());
        registry.add("spring.ai.anthropic.api-key", () -> "stub-key-not-a-real-credential");
    }

    @Test
    void theRequestHasNoSamplingParametersAndNoThinkingBudget() throws Exception {
        String run = reconcileOneMismatch();

        mvc.perform(post("/api/v1/reconciliations/{run}/items/{item}/explanation", run, itemId(run))
                        .header("X-API-Key", EXPLAIN_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.explanation.likelyCause").value("UNKNOWN"))
                .andExpect(jsonPath("$.inputTokens").value(321))
                .andExpect(jsonPath("$.outputTokens").value(87));

        assertThat(BODIES).hasSize(1);
        String body = BODIES.getFirst();
        assertThat(JsonPath.<String>read(body, "$.model")).isEqualTo("claude-opus-5-6");
        assertThat(JsonPath.<Integer>read(body, "$.max_tokens")).isEqualTo(2000);
        assertThat(JsonPath.<String>read(body, "$.output_config.effort")).isEqualTo("low");
        assertThat(body).doesNotContain("\"temperature\"", "\"top_p\"", "\"top_k\"", "budget_tokens", "\"disabled\"");
        // Thinking, when present, is adaptive; it is normally omitted, which means the same thing on this model.
        if (body.contains("\"thinking\"")) {
            assertThat(JsonPath.<String>read(body, "$.thinking.type")).isEqualTo("adaptive");
        }
    }

    private String reconcileOneMismatch() throws Exception {
        sendWebhook(paymentSucceeded("evt_3", "pi_diff", 3000, "usd", "crm"));
        String csv = """
                balance_transaction_id,created_utc,currency,gross,fee,net,reporting_category,payment_intent_id
                txn_3,2020-01-01 12:00:00,usd,25.00,1.03,23.97,charge,pi_diff
                """;
        var file = new MockMultipartFile("file", "balance.csv", "text/csv", csv.getBytes());
        String body = mvc.perform(multipart("/api/v1/reconciliations").file(file)
                        .param("from", "2000-01-01T00:00:00Z").param("to", "2100-01-01T00:00:00Z")
                        .header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private long itemId(String run) throws Exception {
        String body = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/reconciliations/{id}", run).header("X-API-Key", READ_KEY))
                .andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(body, "$.items[0].id");
        return id.longValue();
    }

    private static HttpServer startStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/v1/messages", exchange -> {
                BODIES.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] reply = ANSWER.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(reply);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException("could not start the stub server", e);
        }
    }

    private static final String ANSWER = """
            {"id":"msg_test","type":"message","role":"assistant","model":"claude-opus-5-6",
             "content":[{"type":"text","text":"{\\"summary\\": \\"The amounts differ.\\", \\"likelyCause\\": \\"UNKNOWN\\", \\"suggestedActions\\": [\\"Check the payment in the dashboard.\\"], \\"confidence\\": \\"LOW\\"}"}],
             "stop_reason":"end_turn","stop_sequence":null,
             "usage":{"input_tokens":321,"output_tokens":87}}
            """;
}
