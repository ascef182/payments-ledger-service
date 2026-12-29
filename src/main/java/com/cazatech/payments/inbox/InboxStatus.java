package com.cazatech.payments.inbox;

public enum InboxStatus {
    /** Stored, not processed yet. */
    PENDING,
    /** Applied to payments and ledger. */
    PROCESSED,
    /** A type we do not act on, or a stale event with nothing left to apply. */
    IGNORED,
    /** Last attempt failed; will be retried at next_attempt_at. */
    FAILED,
    /** Gave up. Needs a human: fix the cause, then call the retry endpoint. */
    DEAD
}
