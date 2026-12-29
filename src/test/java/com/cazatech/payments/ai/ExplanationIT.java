package com.cazatech.payments.ai;

import static com.cazatech.payments.support.StripeTestEvents.chargeRefunded;
import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cazatech.payments.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The explanation endpoint with the model replaced by a stub: no network, no API key, no cost.
 * The daily limit is 2 here so the cap can be reached in one test.
 */
@TestPropertySource(properties = {"app.ai.enabled=true", "app.ai.daily-limit=2"})
class ExplanationIT extends IntegrationTest {

    static final String VALID = """
            {"summary": "The provider charged 25.00 USD and the ledger recorded 30.00 USD.",
             "likelyCause": "UNKNOWN",
             "suggestedActions": ["Compare the payment in the Stripe dashboard."],
             "confidence": "LOW"}
            """;

    @MockitoBean
    ChatModel chatModel;

    @Test
    void theFirstCallGeneratesAndTheSecondReturnsTheCachedAnswer() throws Exception {
        String run = reconcileScenario();
        long item = itemId(run, "pi_diff");
        when(chatModel.call(any(Prompt.class))).thenReturn(reply(VALID, "end_turn", 1200, 310));

        mvc.perform(explain(run, item, EXPLAIN_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cached").value(false))
                .andExpect(jsonPath("$.explanation.likelyCause").value("UNKNOWN"))
                .andExpect(jsonPath("$.explanation.confidence").value("LOW"))
                .andExpect(jsonPath("$.facts.paymentIntentId").value("pi_diff"))
                .andExpect(jsonPath("$.facts.status").value("AMOUNT_MISMATCH"))
                .andExpect(jsonPath("$.facts.chargedDelta").value(-500))
                .andExpect(jsonPath("$.inputTokens").value(1200))
                .andExpect(jsonPath("$.outputTokens").value(310));

        mvc.perform(explain(run, item, EXPLAIN_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cached").value(true))
                .andExpect(jsonPath("$.inputTokens").value(1200));

        verify(chatModel, times(1)).call(any(Prompt.class));
        // The model was given the facts, and only the facts of this item.
        verify(chatModel).call(argThat((Prompt p) -> p.getContents().contains("pi_diff")
                && !p.getContents().contains("pi_lost_webhook")));
        assertThat(count("reconciliation_explanations")).isEqualTo(1);
    }

    @Test
    void theDailyLimitStopsPaidCallsWithAProblem429() throws Exception {
        String run = reconcileScenario();
        when(chatModel.call(any(Prompt.class))).thenReturn(reply(VALID, "end_turn", 100, 50));

        mvc.perform(explain(run, itemId(run, "pi_diff"), EXPLAIN_KEY)).andExpect(status().isOk());
        mvc.perform(explain(run, itemId(run, "pi_lost_webhook"), EXPLAIN_KEY)).andExpect(status().isOk());
        mvc.perform(explain(run, itemId(run, "pi_not_in_report"), EXPLAIN_KEY))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("daily limit of 2")));

        verify(chatModel, times(2)).call(any(Prompt.class));
    }

    @Test
    void aMatchedItemIsNotExplained() throws Exception {
        String run = reconcileScenario();
        mvc.perform(explain(run, itemId(run, "pi_match"), EXPLAIN_KEY))
                .andExpect(status().isBadRequest());
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void anAnswerThatIsNotValidJsonIsA502AndIsRecorded() throws Exception {
        String run = reconcileScenario();
        when(chatModel.call(any(Prompt.class))).thenReturn(reply("Sure! The provider charged more.", "end_turn", 90, 20));

        mvc.perform(explain(run, itemId(run, "pi_diff"), EXPLAIN_KEY))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502));

        // Nothing is cached, but the paid call is on record.
        assertThat(jdbc.sql("SELECT count(*) FROM reconciliation_explanations WHERE outcome = 'REJECTED'")
                .query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM reconciliation_explanations WHERE outcome = 'ACCEPTED'")
                .query(Long.class).single()).isZero();
    }

    @Test
    void aRefusalIsA502() throws Exception {
        String run = reconcileScenario();
        when(chatModel.call(any(Prompt.class))).thenReturn(reply("", "refusal", 80, 0));

        mvc.perform(explain(run, itemId(run, "pi_diff"), EXPLAIN_KEY)).andExpect(status().isBadGateway());
    }

    @Test
    void aKeyWithoutTheExplainScopeIsForbidden() throws Exception {
        String run = reconcileScenario();
        mvc.perform(explain(run, itemId(run, "pi_diff"), ADMIN_KEY)).andExpect(status().isForbidden());
        mvc.perform(explain(run, itemId(run, "pi_diff"), READ_KEY)).andExpect(status().isForbidden());
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void anItemOfAnotherRunIsNotFound() throws Exception {
        String run = reconcileScenario();
        mvc.perform(explain("00000000-0000-0000-0000-000000000000", itemId(run, "pi_diff"), EXPLAIN_KEY))
                .andExpect(status().isNotFound());
        verify(chatModel, never()).call(any(Prompt.class));
    }

    /** Stores the reconciliation used by these tests and returns its id. */
    String reconcileScenario() throws Exception {
        sendWebhook(paymentSucceeded("evt_1", "pi_match", 5000, "usd", "bladiq"));
        sendWebhook(chargeRefunded("evt_2", "pi_match", 5000, 1000, "usd"));
        sendWebhook(paymentSucceeded("evt_3", "pi_diff", 3000, "usd", "crm"));
        sendWebhook(paymentSucceeded("evt_4", "pi_not_in_report", 700, "usd", "crm"));
        String csv = """
                balance_transaction_id,created_utc,currency,gross,fee,net,reporting_category,payment_intent_id
                txn_1,2020-01-01 10:00:00,usd,50.00,1.75,48.25,charge,pi_match
                txn_2,2020-01-01 11:00:00,usd,-10.00,0.00,-10.00,refund,pi_match
                txn_3,2020-01-01 12:00:00,usd,25.00,1.03,23.97,charge,pi_diff
                txn_4,2020-01-01 13:00:00,usd,9.00,0.56,8.44,charge,pi_lost_webhook
                txn_5,2020-01-02 00:00:00,usd,-60.00,0.00,-60.00,payout,
                """;
        var file = new MockMultipartFile("file", "balance_2020-01.csv", "text/csv", csv.getBytes());
        String body = mvc.perform(multipart("/api/v1/reconciliations").file(file)
                        .param("from", "2000-01-01T00:00:00Z").param("to", "2100-01-01T00:00:00Z")
                        .header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    /** The database id of one item of a run, looked up by its payment intent. */
    long itemId(String run, String paymentIntent) throws Exception {
        String body = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/reconciliations/{id}", run).header("X-API-Key", READ_KEY))
                .andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(body, "$.items[?(@.providerPaymentId == '" + paymentIntent + "')].id");
        return ids.getFirst().longValue();
    }

    private static org.springframework.test.web.servlet.RequestBuilder explain(String run, long item, String key) {
        return post("/api/v1/reconciliations/{run}/items/{item}/explanation", run, item).header("X-API-Key", key);
    }

    static ChatResponse reply(String text, String stopReason, int inputTokens, int outputTokens) {
        var generation = new Generation(new AssistantMessage(text),
                ChatGenerationMetadata.builder().finishReason(stopReason).build());
        var metadata = ChatResponseMetadata.builder().usage(new DefaultUsage(inputTokens, outputTokens)).build();
        return new ChatResponse(List.of(generation), metadata);
    }
}
