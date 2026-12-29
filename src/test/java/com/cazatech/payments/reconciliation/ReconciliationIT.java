package com.cazatech.payments.reconciliation;

import static com.cazatech.payments.support.StripeTestEvents.chargeRefunded;
import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cazatech.payments.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class ReconciliationIT extends IntegrationTest {

    @Test
    void comparesTheStripeReportWithTheLedger() throws Exception {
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
                .andExpect(jsonPath("$.providerRows").value(5))
                .andExpect(jsonPath("$.counts.MATCHED").value(1))
                .andExpect(jsonPath("$.counts.AMOUNT_MISMATCH").value(1))
                .andExpect(jsonPath("$.counts.MISSING_IN_LEDGER").value(1))
                .andExpect(jsonPath("$.counts.MISSING_AT_PROVIDER").value(1))
                .andExpect(jsonPath("$.totals.USD.gross").value(1400))
                .andExpect(jsonPath("$.totals.USD.fees").value(334))
                .andExpect(jsonPath("$.items[?(@.providerPaymentId == 'pi_diff')].detail")
                        .value("charged: provider 2500, ledger 3000"))
                .andReturn().getResponse().getContentAsString();

        String id = body.replaceAll("(?s).*?\"id\":\"([0-9a-f-]{36})\".*", "$1");
        mvc.perform(get("/api/v1/reconciliations/{id}", id).header("X-API-Key", READ_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4));
        mvc.perform(get("/api/v1/reconciliations").header("X-API-Key", READ_KEY))
                .andExpect(jsonPath("$[0].fileName").value("balance_2020-01.csv"));
    }

    @Test
    void matchesAUsdPaymentWhoseReportIsInBrl() throws Exception {
        sendWebhook(paymentSucceeded("evt_brl_1", "pi_usd_brl", 2000, "usd", "bladiq"));
        sendWebhook(chargeRefunded("evt_brl_2", "pi_usd_brl", 2000, 800, "usd"));

        String csv = """
                balance_transaction_id,created_utc,currency,gross,fee,net,reporting_category,payment_intent_id,customer_facing_amount,customer_facing_currency
                txn_b1,2020-01-01 10:00:00,brl,113.58,7.19,106.39,charge,pi_usd_brl,20.00,usd
                txn_b2,2020-01-01 11:00:00,brl,-45.43,0.00,-45.43,refund,pi_usd_brl,-8.00,usd
                """;
        var file = new MockMultipartFile("file", "balance_brl.csv", "text/csv", csv.getBytes());

        mvc.perform(multipart("/api/v1/reconciliations").file(file)
                        .param("from", "2000-01-01T00:00:00Z").param("to", "2100-01-01T00:00:00Z")
                        .header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.counts.MATCHED").value(1))
                .andExpect(jsonPath("$.counts.AMOUNT_MISMATCH").value(0))
                .andExpect(jsonPath("$.totalsBasis").value("settlement"))
                .andExpect(jsonPath("$.totals.BRL.gross").value(6815))
                .andExpect(jsonPath("$.items[?(@.providerPaymentId == 'pi_usd_brl')].currency").value("USD"));
    }

    @Test
    void aBadReportIsRejectedWithAClearMessage() throws Exception {
        var file = new MockMultipartFile("file", "bad.csv", "text/csv", "id,amount\n1,2\n".getBytes());
        mvc.perform(multipart("/api/v1/reconciliations").file(file).header("X-API-Key", ADMIN_KEY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("the report is missing column(s)")));
    }

    @Test
    void uploadingNeedsTheWriteScope() throws Exception {
        var file = new MockMultipartFile("file", "x.csv", "text/csv", "a\n".getBytes());
        mvc.perform(multipart("/api/v1/reconciliations").file(file).header("X-API-Key", READ_KEY))
                .andExpect(status().isForbidden());
    }
}
