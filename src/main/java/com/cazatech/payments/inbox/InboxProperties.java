package com.cazatech.payments.inbox;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param inlineProcessing try to process an event right after storing it, inside the webhook request
 * @param pollerEnabled    run the background poller that picks up retries and anything left behind
 * @param pollInterval     delay between poller runs
 * @param batchSize        events handled per poller run
 * @param maxAttempts      after this many failures an event is moved to DEAD for a human to look at
 * @param baseBackoff      first retry delay; doubles on every failure
 * @param maxBackoff       upper bound for the retry delay
 */
@Validated
@ConfigurationProperties("app.inbox")
public record InboxProperties(
        boolean inlineProcessing,
        boolean pollerEnabled,
        @NotNull Duration pollInterval,
        @Min(1) int batchSize,
        @Min(1) int maxAttempts,
        @NotNull Duration baseBackoff,
        @NotNull Duration maxBackoff) {

    public Duration backoffFor(int attempt) {
        int exponent = Math.min(Math.max(attempt - 1, 0), 30);
        Duration delay = baseBackoff.multipliedBy(1L << exponent);
        return delay.compareTo(maxBackoff) > 0 ? maxBackoff : delay;
    }
}
