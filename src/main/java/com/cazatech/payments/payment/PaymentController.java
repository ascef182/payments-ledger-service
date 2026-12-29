package com.cazatech.payments.payment;

import com.cazatech.payments.common.NotFoundException;
import com.cazatech.payments.ledger.LedgerRepository;
import com.cazatech.payments.ledger.LedgerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
@Tag(name = "Payments")
@Validated
@Transactional(readOnly = true)
class PaymentController {

    private final PaymentRepository payments;
    private final LedgerService ledger;

    PaymentController(PaymentRepository payments, LedgerService ledger) {
        this.payments = payments;
        this.ledger = ledger;
    }

    @GetMapping
    @Operation(summary = "List payments, newest first")
    List<Payment> list(@RequestParam(required = false) String product,
                       @RequestParam(required = false) PaymentStatus status,
                       @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
                       @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return payments.search(product, status, limit, offset);
    }

    @GetMapping("/{id}")
    @Operation(summary = "One payment with its journal entries")
    PaymentDetail get(@PathVariable UUID id) {
        Payment payment = payments.findById(id).orElseThrow(() -> new NotFoundException("payment " + id + " not found"));
        return new PaymentDetail(payment, ledger.entriesForPayment(id));
    }

    record PaymentDetail(Payment payment, List<LedgerRepository.JournalEntryView> journalEntries) {
    }
}
