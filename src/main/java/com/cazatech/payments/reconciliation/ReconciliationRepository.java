package com.cazatech.payments.reconciliation;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
class ReconciliationRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    ReconciliationRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    UUID save(String provider, String fileName, Instant from, Instant to, int providerRows,
              Map<ReconciliationStatus, Integer> counts, Map<String, ReconciliationReport.CurrencyTotals> totals,
              List<ReconciliationItem> items) {
        UUID id = jdbc.sql("""
                        INSERT INTO reconciliation_runs (provider, file_name, period_from, period_to, provider_rows,
                            matched, amount_mismatch, missing_in_ledger, missing_at_provider, totals)
                        VALUES (:provider, :fileName, :from, :to, :rows, :matched, :mismatch, :missingLedger,
                                :missingProvider, CAST(:totals AS jsonb))
                        RETURNING id""")
                .param("provider", provider)
                .param("fileName", fileName)
                .param("from", from == null ? null : from.atOffset(ZoneOffset.UTC))
                .param("to", to == null ? null : to.atOffset(ZoneOffset.UTC))
                .param("rows", providerRows)
                .param("matched", counts.get(ReconciliationStatus.MATCHED))
                .param("mismatch", counts.get(ReconciliationStatus.AMOUNT_MISMATCH))
                .param("missingLedger", counts.get(ReconciliationStatus.MISSING_IN_LEDGER))
                .param("missingProvider", counts.get(ReconciliationStatus.MISSING_AT_PROVIDER))
                .param("totals", objectMapper.writeValueAsString(totals))
                .query(UUID.class)
                .single();
        for (ReconciliationItem item : items) {
            jdbc.sql("""
                            INSERT INTO reconciliation_items (run_id, provider_payment_id, currency, status,
                                provider_charged, provider_refunded, ledger_charged, ledger_refunded, detail,
                                settlement_currency, settlement_gross, settlement_fee)
                            VALUES (:runId, :pi, :currency, :status, :pc, :pr, :lc, :lr, :detail,
                                :sCurrency, :sGross, :sFee)""")
                    .param("runId", id)
                    .param("pi", item.providerPaymentId())
                    .param("currency", item.currency())
                    .param("status", item.status().name())
                    .param("pc", item.providerCharged())
                    .param("pr", item.providerRefunded())
                    .param("lc", item.ledgerCharged())
                    .param("lr", item.ledgerRefunded())
                    .param("detail", item.detail())
                    .param("sCurrency", item.settlementCurrency())
                    .param("sGross", item.settlementGross())
                    .param("sFee", item.settlementFee())
                    .update();
        }
        return id;
    }

    Optional<ReconciliationReport> find(UUID id) {
        return jdbc.sql("SELECT * FROM reconciliation_runs WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> {
                    Map<ReconciliationStatus, Integer> counts = new EnumMap<>(ReconciliationStatus.class);
                    counts.put(ReconciliationStatus.MATCHED, rs.getInt("matched"));
                    counts.put(ReconciliationStatus.AMOUNT_MISMATCH, rs.getInt("amount_mismatch"));
                    counts.put(ReconciliationStatus.MISSING_IN_LEDGER, rs.getInt("missing_in_ledger"));
                    counts.put(ReconciliationStatus.MISSING_AT_PROVIDER, rs.getInt("missing_at_provider"));
                    Map<String, ReconciliationReport.CurrencyTotals> totals = objectMapper.readValue(
                            rs.getString("totals"), new TypeReference<>() { });
                    return new ReconciliationReport(
                            rs.getObject("id", UUID.class),
                            rs.getString("file_name"),
                            instant(rs.getObject("period_from", OffsetDateTime.class)),
                            instant(rs.getObject("period_to", OffsetDateTime.class)),
                            rs.getInt("provider_rows"),
                            counts,
                            totals,
                            ReconciliationReport.TOTALS_BASIS,
                            items(id),
                            instant(rs.getObject("created_at", OffsetDateTime.class)));
                })
                .optional();
    }

    List<RunSummary> list(int limit) {
        return jdbc.sql("""
                        SELECT id, file_name, created_at, provider_rows, matched, amount_mismatch,
                               missing_in_ledger, missing_at_provider
                          FROM reconciliation_runs ORDER BY created_at DESC LIMIT :limit""")
                .param("limit", limit)
                .query((rs, n) -> new RunSummary(rs.getObject("id", UUID.class), rs.getString("file_name"),
                        instant(rs.getObject("created_at", OffsetDateTime.class)), rs.getInt("provider_rows"),
                        rs.getInt("matched"), rs.getInt("amount_mismatch"), rs.getInt("missing_in_ledger"),
                        rs.getInt("missing_at_provider")))
                .list();
    }

    private List<ReconciliationItem> items(UUID runId) {
        return jdbc.sql("""
                        SELECT id, provider_payment_id, currency, status, provider_charged, provider_refunded,
                               ledger_charged, ledger_refunded, detail,
                               settlement_currency, settlement_gross, settlement_fee
                          FROM reconciliation_items WHERE run_id = :runId ORDER BY status, provider_payment_id""")
                .param("runId", runId)
                .query((rs, n) -> new ReconciliationItem(
                        rs.getString("provider_payment_id"),
                        rs.getString("currency"),
                        ReconciliationStatus.valueOf(rs.getString("status")),
                        (Long) rs.getObject("provider_charged"),
                        (Long) rs.getObject("provider_refunded"),
                        (Long) rs.getObject("ledger_charged"),
                        (Long) rs.getObject("ledger_refunded"),
                        rs.getString("detail"),
                        rs.getLong("id"),
                        rs.getString("settlement_currency"),
                        (Long) rs.getObject("settlement_gross"),
                        (Long) rs.getObject("settlement_fee")))
                .list();
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    record RunSummary(UUID id, String fileName, Instant createdAt, int providerRows, int matched, int amountMismatch,
                      int missingInLedger, int missingAtProvider) {
    }
}
