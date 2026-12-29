package com.cazatech.payments.payment;

import static com.cazatech.payments.support.StripeTestEvents.chargeRefunded;
import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cazatech.payments.inbox.InboxProcessor;
import com.cazatech.payments.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RefundAndRetryIT extends IntegrationTest {

    @Autowired
    InboxProcessor processor;

    private String paymentStatus(String pi) {
        return jdbc.sql("SELECT status FROM payments WHERE provider_payment_id = :pi").param("pi", pi)
                .query(String.class).single();
    }

    @Test
    void partialThenFullRefund() throws Exception {
        sendWebhook(paymentSucceeded("evt_pay", "pi_r", 10000, "usd", "bladiq"));
        sendWebhook(chargeRefunded("evt_r1", "pi_r", 10000, 3000, "usd")).andExpect(status().isOk());

        assertThat(paymentStatus("pi_r")).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(balance("contra-revenue:refunds:bladiq")).isEqualTo(3000);
        assertThat(balance("assets:stripe:balance")).isEqualTo(7000);

        sendWebhook(chargeRefunded("evt_r2", "pi_r", 10000, 10000, "usd"));
        assertThat(paymentStatus("pi_r")).isEqualTo("REFUNDED");
        assertThat(balance("contra-revenue:refunds:bladiq")).isEqualTo(10000);
        assertThat(balance("assets:stripe:balance")).isZero();
        assertThat(count("journal_entries")).isEqualTo(3);
    }

    @Test
    void aStaleRefundEventArrivingLateChangesNothing() throws Exception {
        sendWebhook(paymentSucceeded("evt_pay", "pi_late", 5000, "usd", "crm"));
        sendWebhook(chargeRefunded("evt_full", "pi_late", 5000, 5000, "usd"));
        sendWebhook(chargeRefunded("evt_partial_old", "pi_late", 5000, 2000, "usd")).andExpect(status().isOk());

        assertThat(inboxStatus("evt_partial_old")).isEqualTo("IGNORED");
        assertThat(balance("contra-revenue:refunds:crm")).isEqualTo(5000);
    }

    @Test
    void aRefundThatArrivesBeforeItsPaymentIsRetriedLater() throws Exception {
        sendWebhook(chargeRefunded("evt_early", "pi_order", 4000, 1000, "usd")).andExpect(status().isOk());
        assertThat(inboxStatus("evt_early")).isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT last_error FROM inbox_events").query(String.class).single())
                .contains("not recorded yet");

        sendWebhook(paymentSucceeded("evt_pay", "pi_order", 4000, "usd", "dragenda"));
        Thread.sleep(20); // let the (1 ms in tests) backoff pass
        assertThat(processor.drain(10)).isEqualTo(1);

        assertThat(inboxStatus("evt_early")).isEqualTo("PROCESSED");
        assertThat(paymentStatus("pi_order")).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(balance("assets:stripe:balance")).isEqualTo(3000);
    }

    @Test
    void anEventThatKeepsFailingEndsUpDeadAndCanBeRetried() throws Exception {
        sendWebhook(chargeRefunded("evt_orphan", "pi_never", 4000, 1000, "usd"));
        for (int i = 0; i < 5; i++) {
            Thread.sleep(20);
            processor.drain(10);
        }
        assertThat(inboxStatus("evt_orphan")).isEqualTo("DEAD");
        assertThat(jdbc.sql("SELECT attempts FROM inbox_events").query(Integer.class).single()).isEqualTo(3);

        // An operator fixes the cause (here: the payment finally arrives) and retries the event.
        sendWebhook(paymentSucceeded("evt_pay", "pi_never", 4000, "usd", "crm"));
        long id = jdbc.sql("SELECT id FROM inbox_events WHERE event_id = 'evt_orphan'").query(Long.class).single();
        mvc.perform(post("/api/v1/inbox/events/{id}/retry", id).header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PROCESSED"));
    }

    @Test
    void badDataGoesStraightToDead() throws Exception {
        sendWebhook(paymentSucceeded("evt_cur", "pi_cur", 100, "zzz", "crm")).andExpect(status().isOk());
        assertThat(inboxStatus("evt_cur")).isEqualTo("DEAD");
        assertThat(count("payments")).isZero();
    }

    @Test
    void refundAboveThePaymentAmountIsRejected() throws Exception {
        sendWebhook(paymentSucceeded("evt_pay", "pi_big", 1000, "usd", "crm"));
        sendWebhook(chargeRefunded("evt_big", "pi_big", 1000, 5000, "usd"));
        assertThat(inboxStatus("evt_big")).isEqualTo("DEAD");
        assertThat(balance("assets:stripe:balance")).isEqualTo(1000);
    }
}
