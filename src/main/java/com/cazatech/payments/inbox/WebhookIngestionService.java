package com.cazatech.payments.inbox;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Stores a verified webhook in the inbox. Nothing else happens in this transaction. */
@Service
public class WebhookIngestionService {

    private final InboxRepository inbox;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meters;

    public WebhookIngestionService(InboxRepository inbox, ObjectMapper objectMapper, MeterRegistry meters) {
        this.inbox = inbox;
        this.objectMapper = objectMapper;
        this.meters = meters;
    }

    @Transactional
    public Ingested ingest(String provider, String payload) {
        JsonNode root;
        try {
            root = objectMapper.readTree(payload);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("payload is not valid JSON");
        }
        String eventId = root.path("id").asString("");
        String type = root.path("type").asString("");
        if (eventId.isBlank() || type.isBlank()) {
            throw new IllegalArgumentException("event id and type are required");
        }
        boolean livemode = root.path("livemode").asBoolean(false);

        Ingested result = inbox.insertIfAbsent(provider, eventId, type, livemode, payload)
                .map(id -> new Ingested(id, false))
                .orElseGet(() -> new Ingested(inbox.findId(provider, eventId).orElseThrow(), true));

        meters.counter("payments.webhook.received",
                "provider", provider, "type", type, "duplicate", Boolean.toString(result.duplicate())).increment();
        return result;
    }

    public record Ingested(long inboxId, boolean duplicate) {
    }
}
