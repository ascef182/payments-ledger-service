package com.cazatech.payments.ai;

/** The feature is switched off (app.ai.enabled=false). */
final class AiDisabledException extends RuntimeException {

    AiDisabledException() {
        super("AI explanations are disabled on this deployment (app.ai.enabled=false)");
    }
}
