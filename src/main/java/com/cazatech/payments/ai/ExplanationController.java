package com.cazatech.payments.ai;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reconciliations")
@Tag(name = "Reconciliation")
class ExplanationController {

    private final ExplanationService service;

    ExplanationController(ExplanationService service) {
        this.service = service;
    }

    @PostMapping("/{runId}/items/{itemId}/explanation")
    @Operation(summary = "Explain why a reconciliation item is not MATCHED (AI, read-only, costs money)",
            description = "Requires scope reconciliation:explain. The model only explains the facts returned in the "
                    + "response; it never changes data. Repeated calls for unchanged facts return the cached answer. "
                    + "Disabled unless app.ai.enabled is true.")
    ExplanationResponse explain(@PathVariable UUID runId, @PathVariable long itemId) {
        return service.explain(runId, itemId);
    }
}
