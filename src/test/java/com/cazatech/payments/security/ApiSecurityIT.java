package com.cazatech.payments.security;

import static com.cazatech.payments.support.StripeTestEvents.chargeRefunded;
import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cazatech.payments.support.IntegrationTest;
import org.junit.jupiter.api.Test;

class ApiSecurityIT extends IntegrationTest {

    @Test
    void apiCallsWithoutAKeyGet401AsProblemJson() throws Exception {
        mvc.perform(get("/api/v1/payments"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void aWrongKeyGets401() throws Exception {
        mvc.perform(get("/api/v1/payments").header("X-API-Key", "guess")).andExpect(status().isUnauthorized());
    }

    @Test
    void aReadKeyCanReadButNotWrite() throws Exception {
        mvc.perform(get("/api/v1/payments").header("X-API-Key", READ_KEY)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/inbox/drain").header("X-API-Key", READ_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
        mvc.perform(get("/actuator/prometheus").header("X-API-Key", READ_KEY)).andExpect(status().isForbidden());
    }

    @Test
    void anAdminKeyCanWriteAndScrapeMetrics() throws Exception {
        mvc.perform(post("/api/v1/inbox/drain").header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(0));
        mvc.perform(get("/actuator/prometheus").header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("payments_inbox_events")));
    }

    @Test
    void healthAndDocsArePublicAndEverythingElseIsDenied() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Payments Ledger Service"));
        mvc.perform(get("/actuator/env").header("X-API-Key", ADMIN_KEY)).andExpect(status().isForbidden());
        mvc.perform(get("/somewhere-else")).andExpect(status().isUnauthorized());
    }

    @Test
    void readEndpointsReturnPaymentsLedgerAndInboxData() throws Exception {
        sendWebhook(paymentSucceeded("evt_1", "pi_1", 2000, "usd", "bladiq"));
        sendWebhook(chargeRefunded("evt_2", "pi_1", 2000, 500, "usd"));
        sendWebhook(chargeRefunded("evt_3", "pi_unknown", 2000, 500, "usd"));

        String id = jdbc.sql("SELECT id::text FROM payments").query(String.class).single();
        mvc.perform(get("/api/v1/payments").param("product", "bladiq").param("status", "PARTIALLY_REFUNDED")
                        .header("X-API-Key", READ_KEY))
                .andExpect(jsonPath("$[0].providerPaymentId").value("pi_1"));
        mvc.perform(get("/api/v1/payments/{id}", id).header("X-API-Key", READ_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.refundedAmount").value(500))
                .andExpect(jsonPath("$.journalEntries.length()").value(2))
                .andExpect(jsonPath("$.journalEntries[0].lines.length()").value(2));
        mvc.perform(get("/api/v1/payments/{id}", "00000000-0000-0000-0000-000000000000").header("X-API-Key", READ_KEY))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/ledger/trial-balance").header("X-API-Key", READ_KEY))
                .andExpect(jsonPath("$[0].currency").value("USD"))
                .andExpect(jsonPath("$[0].balanced").value(true))
                .andExpect(jsonPath("$[0].debits").value(2500));
        mvc.perform(get("/api/v1/ledger/accounts").header("X-API-Key", READ_KEY))
                .andExpect(jsonPath("$[?(@.code == 'assets:stripe:balance')].balance").value(1500));
        mvc.perform(get("/api/v1/inbox/summary").header("X-API-Key", READ_KEY))
                .andExpect(jsonPath("$.PROCESSED").value(2))
                .andExpect(jsonPath("$.FAILED").value(1));
        mvc.perform(get("/api/v1/inbox/events").param("status", "FAILED").header("X-API-Key", READ_KEY))
                .andExpect(jsonPath("$[0].eventId").value("evt_3"));
        long inboxId = jdbc.sql("SELECT id FROM inbox_events WHERE event_id = 'evt_1'").query(Long.class).single();
        mvc.perform(get("/api/v1/inbox/events/{id}", inboxId).header("X-API-Key", READ_KEY))
                .andExpect(jsonPath("$.status").value("PROCESSED"));
        mvc.perform(post("/api/v1/inbox/events/{id}/retry", inboxId).header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isNotFound());
    }
}
