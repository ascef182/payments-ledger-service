package com.cazatech.payments.webhook;

import static com.cazatech.payments.support.StripeTestEvents.other;
import static com.cazatech.payments.support.StripeTestEvents.paymentFailed;
import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cazatech.payments.support.IntegrationTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class StripeWebhookIT extends IntegrationTest {

    @Test
    void recordsASucceededPaymentInTheLedger() throws Exception {
        sendWebhook(paymentSucceeded("evt_1", "pi_1", 4900, "usd", "bladiq"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false));

        assertThat(inboxStatus("evt_1")).isEqualTo("PROCESSED");
        var payment = jdbc.sql("SELECT product, currency, amount, status, provider_charge_id FROM payments")
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5)))
                .single();
        assertThat(payment).containsExactly("bladiq", "USD", 4900L, "SUCCEEDED", "ch_1");
        assertThat(count("journal_entries")).isEqualTo(1);
        assertThat(balance("assets:stripe:balance")).isEqualTo(4900);
        assertThat(balance("revenue:bladiq")).isEqualTo(-4900);
    }

    @Test
    void aDuplicateDeliveryIsAcknowledgedButNotAppliedTwice() throws Exception {
        String payload = paymentSucceeded("evt_dup", "pi_dup", 1000, "usd", "crm");
        sendWebhook(payload).andExpect(jsonPath("$.duplicate").value(false));
        sendWebhook(payload).andExpect(status().isOk()).andExpect(jsonPath("$.duplicate").value(true));

        assertThat(count("inbox_events")).isEqualTo(1);
        assertThat(count("journal_entries")).isEqualTo(1);
        assertThat(balance("assets:stripe:balance")).isEqualTo(1000);
    }

    @Test
    void theSamePaymentInTwoDifferentEventsIsRecordedOnce() throws Exception {
        sendWebhook(paymentSucceeded("evt_a", "pi_same", 1000, "usd", "crm")).andExpect(status().isOk());
        sendWebhook(paymentSucceeded("evt_b", "pi_same", 1000, "usd", "crm")).andExpect(status().isOk());

        assertThat(count("inbox_events")).isEqualTo(2);
        assertThat(inboxStatus("evt_b")).isEqualTo("IGNORED");
        assertThat(count("journal_entries")).isEqualTo(1);
    }

    @Test
    void concurrentDeliveriesOfTheSameEventApplyItOnce() throws Exception {
        String payload = paymentSucceeded("evt_race", "pi_race", 2500, "usd", "dragenda");
        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            calls.add(() -> {
                start.await();
                return sendWebhook(payload).andReturn().getResponse().getStatus();
            });
        }
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<Integer>> results = calls.stream().map(pool::submit).toList();
            start.countDown();
            for (Future<Integer> f : results) {
                assertThat(f.get()).isEqualTo(200);
            }
        }
        assertThat(count("inbox_events")).isEqualTo(1);
        assertThat(count("journal_entries")).isEqualTo(1);
        assertThat(balance("assets:stripe:balance")).isEqualTo(2500);
    }

    @Test
    void rejectsBadSignaturesAndStoresNothing() throws Exception {
        String payload = paymentSucceeded("evt_bad", "pi_bad", 1000, "usd", "crm");
        long now = Instant.now().getEpochSecond();

        sendWebhook(payload, null).andExpect(status().isBadRequest());
        sendWebhook(payload, StripeSignatureVerifier.sign(payload, "whsec_wrong", now)).andExpect(status().isBadRequest());
        sendWebhook(payload, StripeSignatureVerifier.sign(payload, SECRET, now - 3600))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid webhook signature"));
        sendWebhook(payload.replace("1000", "1"), StripeSignatureVerifier.sign(payload, SECRET, now))
                .andExpect(status().isBadRequest());

        assertThat(count("inbox_events")).isZero();
    }

    @Test
    void acceptsTheSecondSecretDuringRotation() throws Exception {
        String payload = paymentSucceeded("evt_rot", "pi_rot", 1000, "usd", "crm");
        sendWebhook(payload, StripeSignatureVerifier.sign(payload, "whsec_test_rotated", Instant.now().getEpochSecond()))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsSignedButMalformedEvents() throws Exception {
        sendWebhook("{\"type\":\"payment_intent.succeeded\"}").andExpect(status().isBadRequest());
        sendWebhook("not json").andExpect(status().isBadRequest());
        assertThat(count("inbox_events")).isZero();
    }

    @Test
    void ignoresEventTypesWeDoNotHandle() throws Exception {
        sendWebhook(other("evt_cus", "customer.created")).andExpect(status().isOk());
        assertThat(inboxStatus("evt_cus")).isEqualTo("IGNORED");
        assertThat(count("journal_entries")).isZero();
    }

    @Test
    void unknownProductsAreBookedAsUnassigned() throws Exception {
        sendWebhook(paymentSucceeded("evt_p", "pi_p", 300, "brl", "someone-else")).andExpect(status().isOk());
        assertThat(balance("revenue:unassigned")).isEqualTo(-300);
    }

    @Test
    void aFailedAttemptFollowedBySuccessEndsAsSucceeded() throws Exception {
        sendWebhook(paymentFailed("evt_f1", "pi_retry", 800, "usd")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT status FROM payments").query(String.class).single()).isEqualTo("FAILED");
        assertThat(count("journal_entries")).isZero();

        sendWebhook(paymentFailed("evt_f2", "pi_retry", 800, "usd")).andExpect(status().isOk());
        assertThat(inboxStatus("evt_f2")).isEqualTo("IGNORED");

        sendWebhook(paymentSucceeded("evt_s", "pi_retry", 800, "usd", "crm")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT status FROM payments").query(String.class).single()).isEqualTo("SUCCEEDED");
        assertThat(balance("assets:stripe:balance")).isEqualTo(800);
    }
}
