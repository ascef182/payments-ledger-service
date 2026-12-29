package com.cazatech.payments.reconciliation;

/**
 * One payment intent compared with the ledger.
 *
 * <p>{@code id} is assigned when the run is stored (null while the matcher is building items).
 * {@code providerCharged}, {@code providerRefunded} and {@code detail} are in the currency the customer
 * paid. {@code settlement*} are the provider's gross and fee for the same payment intent in the currency
 * its balance is held in; they are null when the report has no such row.
 */
public record ReconciliationItem(
        String providerPaymentId,
        String currency,
        ReconciliationStatus status,
        Long providerCharged,
        Long providerRefunded,
        Long ledgerCharged,
        Long ledgerRefunded,
        String detail,
        Long id,
        String settlementCurrency,
        Long settlementGross,
        Long settlementFee) {

    /** An item the matcher has just built, before it is stored. */
    public ReconciliationItem(String providerPaymentId, String currency, ReconciliationStatus status,
                              Long providerCharged, Long providerRefunded, Long ledgerCharged, Long ledgerRefunded,
                              String detail) {
        this(providerPaymentId, currency, status, providerCharged, providerRefunded, ledgerCharged, ledgerRefunded,
                detail, null, null, null, null);
    }
}
