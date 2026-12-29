package com.cazatech.payments.inbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Background worker for retries and for anything inline processing did not finish.
 * Safe to run on every replica at once thanks to {@code FOR UPDATE SKIP LOCKED}.
 */
@Component
@ConditionalOnProperty(name = "app.inbox.poller-enabled", havingValue = "true", matchIfMissing = true)
class InboxPoller {

    private static final Logger log = LoggerFactory.getLogger(InboxPoller.class);

    private final InboxProcessor processor;
    private final InboxProperties properties;

    InboxPoller(InboxProcessor processor, InboxProperties properties) {
        this.processor = processor;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.inbox.poll-interval}")
    void poll() {
        try {
            int processed = processor.drain(properties.batchSize());
            if (processed > 0) {
                log.debug("Poller processed {} inbox event(s)", processed);
            }
        } catch (RuntimeException e) {
            log.error("Inbox poller run failed", e);
        }
    }
}
