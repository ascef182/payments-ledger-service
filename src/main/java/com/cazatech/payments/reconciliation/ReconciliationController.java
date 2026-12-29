package com.cazatech.payments.reconciliation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/reconciliations")
@Tag(name = "Reconciliation")
@Validated
class ReconciliationController {

    private final ReconciliationService service;

    ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Upload a Stripe itemized balance report (CSV) and compare it with the ledger",
            description = "Items are compared in the currency the customer paid (customer_facing_amount when the "
                    + "report has it). Totals are in the settlement currency; see totalsBasis.")
    ReconciliationReport upload(@RequestPart("file") MultipartFile file,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to)
            throws IOException {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("the uploaded file is empty");
        }
        String name = file.getOriginalFilename() == null ? "report.csv" : file.getOriginalFilename();
        try (InputStream in = file.getInputStream()) {
            return service.reconcile(name, in, from, to);
        }
    }

    @GetMapping
    @Operation(summary = "Latest reconciliation runs")
    List<ReconciliationRepository.RunSummary> list(@RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.list(limit);
    }

    @GetMapping("/{id}")
    @Operation(summary = "One reconciliation run with every item")
    ReconciliationReport get(@PathVariable UUID id) {
        return service.find(id);
    }
}
