package com.cazatech.payments.ai;

/** The daily limit of paid calls has been reached. */
final class AiQuotaExceededException extends RuntimeException {

    AiQuotaExceededException(int limit) {
        super("the daily limit of " + limit + " AI explanations has been reached; try again tomorrow (UTC)");
    }
}
