package com.cazatech.payments.ai;

import java.util.List;

/** The model's answer, after it has been parsed and validated. */
public record Explanation(String summary, LikelyCause likelyCause, List<String> suggestedActions,
                          Confidence confidence) {

    public enum LikelyCause {
        /** A webhook never arrived, or it arrived and failed all its retries (inbox status DEAD). */
        LOST_OR_DEAD_WEBHOOK,
        /** The refund happened outside the period covered by the report. */
        REFUND_OUTSIDE_PERIOD,
        /** The amounts agree in the currency the customer paid; the difference is the settlement currency. */
        CURRENCY_BASIS,
        /** The payment belongs to a Stripe Connect connected account, which this service does not reconcile. */
        STRIPE_CONNECT_OUT_OF_SCOPE,
        /** The events are test-mode data (livemode false). */
        SMOKE_TEST_DATA,
        /** A partial refund explains the difference. */
        PARTIAL_REFUND,
        /** The facts do not support any known cause. */
        UNKNOWN
    }

    public enum Confidence {
        LOW, MEDIUM, HIGH
    }
}
