package com.cazatech.payments.ledger;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ledger")
@Tag(name = "Ledger")
@Transactional(readOnly = true)
class LedgerController {

    private final LedgerRepository repository;

    LedgerController(LedgerRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/accounts")
    @Operation(summary = "Every account with its debits, credits and balance")
    List<LedgerRepository.AccountBalance> accounts() {
        return repository.balances();
    }

    @GetMapping("/trial-balance")
    @Operation(summary = "Total debits vs total credits per currency",
            description = "If the books are healthy, balanced is true for every currency.")
    List<LedgerRepository.TrialBalance> trialBalance() {
        return repository.trialBalance();
    }
}
