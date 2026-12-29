package com.cazatech.payments.reconciliation;

public record ReconciliationItem(
        String providerPaymentId,
        String currency,
        ReconciliationStatus status,
        Long providerCharged,
        Long providerRefunded,
        Long ledgerCharged,
        Long ledgerRefunded,
        String detail) {
}
