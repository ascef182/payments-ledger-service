package com.cazatech.payments.ledger;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way to write to the ledger. Entries are validated here, and the database
 * enforces the same rules again (balanced entries, append-only tables) as a safety net.
 */
@Service
public class LedgerService {

    private final LedgerRepository repository;

    LedgerService(LedgerRepository repository) {
        this.repository = repository;
    }

    /**
     * Records the entry, or does nothing if an entry with the same idempotency key exists.
     *
     * @return the id of the new or the existing entry
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PostResult post(JournalEntryRequest request) {
        for (LedgerLine line : request.lines()) {
            repository.ensureAccount(line.accountCode(), line.currency(), line.accountType());
            AccountType stored = repository.accountType(line.accountCode(), line.currency()).orElseThrow();
            if (stored != line.accountType()) {
                throw new IllegalStateException("account " + line.accountCode() + " is " + stored
                        + ", not " + line.accountType());
            }
        }
        var inserted = repository.insertEntry(request);
        if (inserted.isEmpty()) {
            return new PostResult(repository.entryIdByKey(request.idempotencyKey()), false);
        }
        UUID entryId = inserted.get();
        request.lines().forEach(line -> repository.insertLine(entryId, line));
        repository.checkDeferredConstraintsNow();
        return new PostResult(entryId, true);
    }

    @Transactional(readOnly = true)
    public List<LedgerRepository.JournalEntryView> entriesForPayment(UUID paymentId) {
        return repository.entriesForPayment(paymentId);
    }

    public record PostResult(UUID entryId, boolean created) {
    }
}
