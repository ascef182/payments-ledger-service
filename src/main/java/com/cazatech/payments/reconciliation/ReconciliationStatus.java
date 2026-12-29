package com.cazatech.payments.reconciliation;

public enum ReconciliationStatus {
    /** Provider and ledger agree on charged and refunded amounts. */
    MATCHED,
    /** Both know the payment but the amounts or currency differ. */
    AMOUNT_MISMATCH,
    /** The provider moved money we never recorded (a webhook was lost or failed). */
    MISSING_IN_LEDGER,
    /** We recorded a payment the provider's report does not show for that period. */
    MISSING_AT_PROVIDER
}
