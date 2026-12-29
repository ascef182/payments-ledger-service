package com.cazatech.payments.ai;

/** The model call failed, was refused or cut off, or returned something that is not a valid explanation. */
final class AiOutputException extends RuntimeException {

    AiOutputException(String reason) {
        super(reason);
    }
}
