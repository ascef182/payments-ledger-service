package com.cazatech.payments.webhook;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Stripe settings.
 *
 * @param webhookSecrets one or more signing secrets ({@code whsec_...}). More than one is
 *                       accepted so a secret can be rotated without downtime.
 * @param signatureTolerance how old a signed timestamp may be before we treat the
 *                           request as a replay.
 */
@Validated
@ConfigurationProperties("app.stripe")
public record StripeProperties(
        @NotEmpty List<String> webhookSecrets,
        @NotNull Duration signatureTolerance) {
}
