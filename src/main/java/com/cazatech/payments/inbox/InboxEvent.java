package com.cazatech.payments.inbox;

import java.time.Instant;

public record InboxEvent(
        long id,
        String provider,
        String eventId,
        String eventType,
        boolean livemode,
        String payload,
        InboxStatus status,
        int attempts,
        Instant nextAttemptAt,
        String lastError,
        Instant receivedAt,
        Instant processedAt) {
}
