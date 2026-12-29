package com.cazatech.payments.inbox;

/** The event can never be applied as it is (for example an unknown currency). Retrying will not help. */
public class PermanentProcessingException extends RuntimeException {

    public PermanentProcessingException(String message) {
        super(message);
    }

    public PermanentProcessingException(String message, Throwable cause) {
        super(message, cause);
    }
}
