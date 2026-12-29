package com.cazatech.payments.support;

import java.time.Instant;

/** Minimal Stripe event payloads with the fields this service reads, shaped like the real API. */
public final class StripeTestEvents {

    private StripeTestEvents() {
    }

    public static String paymentSucceeded(String eventId, String paymentIntentId, long amount, String currency,
                                          String product) {
        return """
                {
                  "id": "%s",
                  "object": "event",
                  "type": "payment_intent.succeeded",
                  "created": %d,
                  "livemode": false,
                  "data": {
                    "object": {
                      "id": "%s",
                      "object": "payment_intent",
                      "amount": %d,
                      "amount_received": %d,
                      "currency": "%s",
                      "created": %d,
                      "latest_charge": "ch_%s",
                      "metadata": { "product": "%s" },
                      "status": "succeeded"
                    }
                  }
                }""".formatted(eventId, now(), paymentIntentId, amount, amount, currency, now(),
                paymentIntentId.replace("pi_", ""), product);
    }

    public static String paymentFailed(String eventId, String paymentIntentId, long amount, String currency) {
        return """
                {
                  "id": "%s",
                  "type": "payment_intent.payment_failed",
                  "created": %d,
                  "livemode": false,
                  "data": { "object": {
                    "id": "%s", "object": "payment_intent", "amount": %d, "currency": "%s", "created": %d,
                    "latest_charge": null, "metadata": { "product": "crm" }, "status": "requires_payment_method"
                  } }
                }""".formatted(eventId, now(), paymentIntentId, amount, currency, now());
    }

    public static String chargeRefunded(String eventId, String paymentIntentId, long amount, long amountRefunded,
                                        String currency) {
        return """
                {
                  "id": "%s",
                  "type": "charge.refunded",
                  "created": %d,
                  "livemode": false,
                  "data": { "object": {
                    "id": "ch_%s", "object": "charge", "amount": %d, "amount_refunded": %d,
                    "currency": "%s", "payment_intent": "%s", "refunded": %s
                  } }
                }""".formatted(eventId, now(), paymentIntentId.replace("pi_", ""), amount, amountRefunded, currency,
                paymentIntentId, amountRefunded == amount);
    }

    public static String other(String eventId, String type) {
        return """
                { "id": "%s", "type": "%s", "created": %d, "livemode": false, "data": { "object": { "id": "cus_1" } } }"""
                .formatted(eventId, type, now());
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }
}
