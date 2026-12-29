package com.cazatech.payments.inbox;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies inbox events exactly once.
 *
 * <p>Each event is handled in one database transaction:
 * <pre>
 *   BEGIN
 *     SELECT ... FOR UPDATE SKIP LOCKED      -- claim the event, other workers skip it
 *     SAVEPOINT
 *       handler: payments + journal entry    -- the business change
 *     RELEASE / ROLLBACK TO SAVEPOINT
 *     UPDATE inbox_events SET status = ...   -- PROCESSED, or FAILED with a retry time
 *   COMMIT
 * </pre>
 * The business change and the "processed" mark commit together, so an event can never be
 * applied without being marked, or marked without being applied. The savepoint lets us keep
 * the row lock and record the failure in the same transaction when the handler throws.
 */
@Component
public class InboxProcessor {

    private static final Logger log = LoggerFactory.getLogger(InboxProcessor.class);

    private final InboxRepository inbox;
    private final Map<String, ProviderEventHandler> handlers;
    private final InboxProperties properties;
    private final Clock clock;
    private final MeterRegistry meters;
    private final TransactionTemplate outerTx;
    private final TransactionTemplate savepointTx;

    public InboxProcessor(InboxRepository inbox, List<ProviderEventHandler> handlers, InboxProperties properties,
                          Clock clock, MeterRegistry meters, PlatformTransactionManager txManager) {
        this.inbox = inbox;
        this.handlers = handlers.stream().collect(Collectors.toMap(ProviderEventHandler::provider, Function.identity()));
        this.properties = properties;
        this.clock = clock;
        this.meters = meters;
        this.outerTx = new TransactionTemplate(txManager);
        this.savepointTx = new TransactionTemplate(txManager);
        this.savepointTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    /** Processes the oldest due event, if any. Returns false when there was nothing to do. */
    public boolean processNext() {
        Boolean worked = outerTx.execute(status -> inbox.claimNextDue(clock.instant())
                .map(event -> {
                    handleClaimed(event);
                    return true;
                })
                .orElse(false));
        return Boolean.TRUE.equals(worked);
    }

    /** Processes up to {@code max} due events and returns how many were handled. */
    public int drain(int max) {
        int done = 0;
        while (done < max && processNext()) {
            done++;
        }
        return done;
    }

    /**
     * Best-effort processing of one specific event right after it was received. Any problem is
     * logged and left to the poller: the event is already stored, so nothing is lost.
     */
    public void tryProcess(long inboxId) {
        try {
            outerTx.executeWithoutResult(status ->
                    inbox.claimById(inboxId, clock.instant()).ifPresent(this::handleClaimed));
        } catch (RuntimeException e) {
            log.warn("Inline processing of inbox event {} failed; the poller will retry it", inboxId, e);
        }
    }

    private void handleClaimed(InboxEvent event) {
        ProviderEventHandler handler = handlers.get(event.provider());
        Instant now = clock.instant();
        if (handler == null) {
            fail(event, new PermanentProcessingException("no handler for provider " + event.provider()), now);
            return;
        }
        try {
            ProcessingOutcome outcome = savepointTx.execute(status -> handler.handle(event));
            InboxStatus done = outcome == ProcessingOutcome.APPLIED ? InboxStatus.PROCESSED : InboxStatus.IGNORED;
            inbox.markDone(event.id(), done, now);
            count(event, done);
            log.info("Inbox event {} ({} {}) -> {}", event.id(), event.provider(), event.eventType(), done);
        } catch (RuntimeException e) {
            fail(event, e, now);
        }
    }

    private void fail(InboxEvent event, RuntimeException error, Instant now) {
        int attempts = event.attempts() + 1;
        boolean permanent = error instanceof PermanentProcessingException;
        boolean dead = permanent || attempts >= properties.maxAttempts();
        InboxStatus status = dead ? InboxStatus.DEAD : InboxStatus.FAILED;
        Instant next = dead ? now : now.plus(properties.backoffFor(attempts));
        inbox.recordFailure(event.id(), attempts, status, next, error.getClass().getSimpleName() + ": " + error.getMessage());
        count(event, status);
        if (dead) {
            log.error("Inbox event {} ({} {}) is DEAD after {} attempt(s)", event.id(), event.provider(),
                    event.eventType(), attempts, error);
        } else {
            log.warn("Inbox event {} ({} {}) failed attempt {}; retry at {}: {}", event.id(), event.provider(),
                    event.eventType(), attempts, next, error.getMessage());
        }
    }

    private void count(InboxEvent event, InboxStatus status) {
        meters.counter("payments.inbox.processed", "provider", event.provider(), "outcome", status.name()).increment();
    }
}
