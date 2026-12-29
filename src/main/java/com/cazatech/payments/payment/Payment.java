package com.cazatech.payments.payment;

import java.time.Instant;
import java.util.UUID;

public record Payment(
        UUID id,
        String provider,
        String providerPaymentId,
        String providerChargeId,
        String product,
        String currency,
        long amount,
        long refundedAmount,
        PaymentStatus status,
        Instant providerCreatedAt,
        Instant createdAt,
        Instant updatedAt) {
}
