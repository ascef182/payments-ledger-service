package com.cazatech.payments.ai;

import java.time.Instant;
import java.util.UUID;

/**
 * An explanation with the facts it was based on. {@code cached} is true when the answer was reused
 * because the facts have not changed since it was written; then the tokens are those of the original call.
 */
public record ExplanationResponse(
        UUID runId,
        long itemId,
        String model,
        boolean cached,
        Explanation explanation,
        ExplanationFacts facts,
        int inputTokens,
        int outputTokens,
        Instant generatedAt) {
}
