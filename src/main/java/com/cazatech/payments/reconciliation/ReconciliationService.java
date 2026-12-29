package com.cazatech.payments.reconciliation;

import com.cazatech.payments.common.NotFoundException;
import com.cazatech.payments.payment.Payment;
import com.cazatech.payments.payment.PaymentRepository;
import java.io.InputStream;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReconciliationService {

    static final String PROVIDER = "stripe";

    private final StripeBalanceReportParser parser;
    private final PaymentRepository payments;
    private final ReconciliationRepository repository;

    ReconciliationService(StripeBalanceReportParser parser, PaymentRepository payments,
                          ReconciliationRepository repository) {
        this.parser = parser;
        this.payments = payments;
        this.repository = repository;
    }

    /**
     * Compares a Stripe balance report with the ledger and stores the result.
     *
     * @param from optional start of the period to check for MISSING_AT_PROVIDER; defaults to the earliest row
     * @param to   optional end of the period; defaults to the latest row
     */
    @Transactional
    public ReconciliationReport reconcile(String fileName, InputStream report, Instant from, Instant to) {
        List<ProviderTransaction> rows = parser.parse(report);

        List<Instant> dates = rows.stream().map(ProviderTransaction::createdAt).filter(Objects::nonNull).sorted().toList();
        Instant periodFrom = from != null ? from : dates.isEmpty() ? null : dates.getFirst();
        Instant periodTo = to != null ? to : dates.isEmpty() ? null : dates.getLast();

        List<String> paymentIntents = rows.stream().map(ProviderTransaction::paymentIntentId)
                .filter(Objects::nonNull).distinct().toList();
        Map<String, Payment> ledgerByPi = payments.findByProviderIds(PROVIDER, paymentIntents).stream()
                .collect(Collectors.toMap(Payment::providerPaymentId, Function.identity()));
        List<Payment> ledgerInPeriod = periodFrom == null || periodTo == null ? List.of()
                : payments.findChargedBetween(PROVIDER, periodFrom, periodTo);

        List<ReconciliationItem> items = ReconciliationMatcher.match(rows, ledgerByPi, ledgerInPeriod);

        Map<ReconciliationStatus, Integer> counts = new EnumMap<>(ReconciliationStatus.class);
        for (ReconciliationStatus s : ReconciliationStatus.values()) {
            counts.put(s, 0);
        }
        items.forEach(i -> counts.merge(i.status(), 1, Integer::sum));

        Map<String, ReconciliationReport.CurrencyTotals> totals = new TreeMap<>();
        rows.stream().sorted(Comparator.comparing(ProviderTransaction::currency)).forEach(r -> totals.merge(r.currency(),
                new ReconciliationReport.CurrencyTotals(r.gross(), r.fee(), r.gross() - r.fee()),
                (a, b) -> new ReconciliationReport.CurrencyTotals(a.gross() + b.gross(), a.fees() + b.fees(),
                        a.net() + b.net())));

        UUID id = repository.save(PROVIDER, fileName, periodFrom, periodTo, rows.size(), counts, totals, items);
        return repository.find(id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public ReconciliationReport find(UUID id) {
        return repository.find(id).orElseThrow(() -> new NotFoundException("reconciliation " + id + " not found"));
    }

    @Transactional(readOnly = true)
    public List<ReconciliationRepository.RunSummary> list(int limit) {
        return repository.list(limit);
    }
}
