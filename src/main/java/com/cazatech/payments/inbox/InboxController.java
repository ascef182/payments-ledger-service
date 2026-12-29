package com.cazatech.payments.inbox;

import com.cazatech.payments.common.NotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/inbox")
@Tag(name = "Inbox", description = "Operate the event inbox: inspect failures, retry, drain")
@Validated
class InboxController {

    private final InboxRepository inbox;
    private final InboxProcessor processor;
    private final Clock clock;

    InboxController(InboxRepository inbox, InboxProcessor processor, Clock clock) {
        this.inbox = inbox;
        this.processor = processor;
        this.clock = clock;
    }

    @GetMapping("/summary")
    @Operation(summary = "Count events per status")
    Map<InboxStatus, Long> summary() {
        return inbox.countByStatus();
    }

    @GetMapping("/events")
    @Operation(summary = "List events by status (newest first)")
    List<InboxEventView> list(@RequestParam(defaultValue = "DEAD") InboxStatus status,
                              @RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
        return inbox.findByStatus(status, limit).stream().map(InboxEventView::of).toList();
    }

    @GetMapping("/events/{id}")
    @Operation(summary = "Show one event, including its raw payload")
    InboxEvent get(@PathVariable long id) {
        return inbox.findById(id).orElseThrow(() -> new NotFoundException("inbox event " + id + " not found"));
    }

    @PostMapping("/events/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Put a DEAD or FAILED event back in the queue")
    Map<String, Object> retry(@PathVariable long id) {
        if (!inbox.requeue(id, clock.instant())) {
            throw new NotFoundException("inbox event " + id + " is not DEAD or FAILED");
        }
        processor.tryProcess(id);
        return Map.of("id", id, "status", inbox.findById(id).map(InboxEvent::status).orElseThrow());
    }

    @PostMapping("/drain")
    @Operation(summary = "Process due events now",
            description = "For platforms that pause CPU between requests (Cloud Run): call it from a scheduler.")
    Map<String, Integer> drain(@RequestParam(defaultValue = "100") @Min(1) @Max(1000) int max) {
        return Map.of("processed", processor.drain(max));
    }

    record InboxEventView(long id, String provider, String eventId, String eventType, InboxStatus status,
                          int attempts, String lastError, java.time.Instant receivedAt,
                          java.time.Instant nextAttemptAt) {
        static InboxEventView of(InboxEvent e) {
            return new InboxEventView(e.id(), e.provider(), e.eventId(), e.eventType(), e.status(), e.attempts(),
                    e.lastError(), e.receivedAt(), e.nextAttemptAt());
        }
    }
}
