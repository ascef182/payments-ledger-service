package com.cazatech.payments.inbox;

/** The event cannot be applied yet (for example a refund arrived before its payment). Try again later. */
public class RetryableProcessingException extends RuntimeException {

    public RetryableProcessingException(String message) {
        super(message);
    }
}
