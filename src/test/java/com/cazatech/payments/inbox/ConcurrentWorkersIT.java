package com.cazatech.payments.inbox;

import static com.cazatech.payments.support.StripeTestEvents.paymentSucceeded;
import static org.assertj.core.api.Assertions.assertThat;

import com.cazatech.payments.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Several replicas draining the same inbox never process an event twice. */
class ConcurrentWorkersIT extends IntegrationTest {

    @Autowired
    WebhookIngestionService ingestion;

    @Autowired
    InboxProcessor processor;

    @Test
    void fourWorkersShareTheBacklogWithoutDoubleProcessing() throws Exception {
        int events = 60;
        for (int i = 0; i < events; i++) {
            ingestion.ingest("stripe", paymentSucceeded("evt_" + i, "pi_" + i, 100, "usd", "crm"));
        }

        List<Future<Integer>> workers = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (int w = 0; w < 4; w++) {
                workers.add(pool.submit(() -> processor.drain(1000)));
            }
        }
        int total = 0;
        for (Future<Integer> f : workers) {
            total += f.get();
        }

        assertThat(total).isEqualTo(events);
        assertThat(count("journal_entries")).isEqualTo(events);
        assertThat(jdbc.sql("SELECT count(*) FROM inbox_events WHERE status = 'PROCESSED'").query(Long.class).single())
                .isEqualTo(events);
        assertThat(balance("assets:stripe:balance")).isEqualTo(events * 100L);
    }
}
