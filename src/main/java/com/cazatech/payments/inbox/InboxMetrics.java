package com.cazatech.payments.inbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/** Exposes the inbox backlog per status, e.g. to alert when DEAD is above zero. */
@Component
class InboxMetrics implements MeterBinder {

    private final InboxRepository inbox;

    InboxMetrics(InboxRepository inbox) {
        this.inbox = inbox;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (InboxStatus status : new InboxStatus[] {InboxStatus.PENDING, InboxStatus.FAILED, InboxStatus.DEAD}) {
            Gauge.builder("payments.inbox.events", inbox, repo -> repo.countByStatus().get(status))
                    .tag("status", status.name())
                    .description("Inbox events by status")
                    .register(registry);
        }
    }
}
