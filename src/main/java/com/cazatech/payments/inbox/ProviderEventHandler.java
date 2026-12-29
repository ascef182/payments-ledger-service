package com.cazatech.payments.inbox;

/**
 * Turns one provider event into payments and ledger changes. Implementations run inside a
 * database transaction together with the inbox status update, so either everything is
 * applied and the event is marked processed, or nothing is.
 */
public interface ProviderEventHandler {

    String provider();

    ProcessingOutcome handle(InboxEvent event);
}
