package com.cazatech.payments.ai;

/** The model's answer does not match the expected shape or its validation rules. */
final class InvalidExplanationException extends RuntimeException {

    InvalidExplanationException(String reason) {
        super(reason);
    }
}
