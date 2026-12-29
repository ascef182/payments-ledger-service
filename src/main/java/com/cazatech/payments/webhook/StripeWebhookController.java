package com.cazatech.payments.webhook;

import com.cazatech.payments.inbox.InboxProcessor;
import com.cazatech.payments.inbox.InboxProperties;
import com.cazatech.payments.inbox.WebhookIngestionService;
import com.cazatech.payments.inbox.WebhookIngestionService.Ingested;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/webhooks")
@Tag(name = "Webhooks")
class StripeWebhookController {

    public static final String PROVIDER = "stripe";

    private final StripeSignatureVerifier verifier;
    private final WebhookIngestionService ingestion;
    private final InboxProcessor processor;
    private final InboxProperties inboxProperties;

    StripeWebhookController(StripeSignatureVerifier verifier, WebhookIngestionService ingestion,
                            InboxProcessor processor, InboxProperties inboxProperties) {
        this.verifier = verifier;
        this.ingestion = ingestion;
        this.processor = processor;
        this.inboxProperties = inboxProperties;
    }

    /**
     * Accepts a Stripe event. The body is taken as a raw String because the signature
     * covers the exact bytes Stripe sent.
     *
     * <p>Order of work: verify, store in the inbox (committed), answer 200. Processing
     * happens afterwards and can fail and retry without Stripe ever seeing an error,
     * because the event is already safely stored.
     */
    @PostMapping(path = "/stripe", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Receive a Stripe event", description = "Authenticated by the Stripe-Signature header, not by API key.")
    @SecurityRequirements
    WebhookAck receive(@RequestBody String payload,
                       @RequestHeader(name = "Stripe-Signature", required = false) String signature) {
        verifier.verify(payload, signature);
        Ingested ingested = ingestion.ingest(PROVIDER, payload);
        if (!ingested.duplicate() && inboxProperties.inlineProcessing()) {
            processor.tryProcess(ingested.inboxId());
        }
        return new WebhookAck(true, ingested.duplicate());
    }

    record WebhookAck(boolean received, boolean duplicate) {
    }
}
