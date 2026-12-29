package com.cazatech.payments.payment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentRepository {

    private static final String COLUMNS = """
            id, provider, provider_payment_id, provider_charge_id, product, currency, amount,
            refunded_amount, status, provider_created_at, created_at, updated_at""";

    private final JdbcClient jdbc;

    public PaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Row-locks the payment so concurrent events for the same payment are applied one after another. */
    public Optional<Payment> findForUpdate(String provider, String providerPaymentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE provider = :provider AND provider_payment_id = :pid FOR UPDATE")
                .param("provider", provider)
                .param("pid", providerPaymentId)
                .query(PaymentRepository::map)
                .optional();
    }

    /**
     * Inserts the payment, or returns empty if another transaction created it first. The caller
     * then re-reads it with {@link #findForUpdate} and continues.
     */
    public Optional<Payment> insert(String provider, String providerPaymentId, String chargeId, String product,
                                    String currency, long amount, PaymentStatus status, Instant providerCreatedAt) {
        return jdbc.sql("""
                        INSERT INTO payments (provider, provider_payment_id, provider_charge_id, product, currency,
                                              amount, status, provider_created_at)
                        VALUES (:provider, :pid, :chargeId, :product, :currency, :amount, :status, :createdAt)
                        ON CONFLICT (provider, provider_payment_id) DO NOTHING
                        RETURNING""" + " " + COLUMNS)
                .param("provider", provider)
                .param("pid", providerPaymentId)
                .param("chargeId", chargeId)
                .param("product", product)
                .param("currency", currency)
                .param("amount", amount)
                .param("status", status.name())
                .param("createdAt", providerCreatedAt.atOffset(ZoneOffset.UTC))
                .query(PaymentRepository::map)
                .optional();
    }

    public void markSucceeded(UUID id, String chargeId, long amount) {
        jdbc.sql("""
                        UPDATE payments
                           SET status = 'SUCCEEDED', amount = :amount,
                               provider_charge_id = COALESCE(:chargeId, provider_charge_id), updated_at = now()
                         WHERE id = :id""")
                .param("id", id)
                .param("chargeId", chargeId)
                .param("amount", amount)
                .update();
    }

    public void updateRefunded(UUID id, long refundedAmount, PaymentStatus status) {
        jdbc.sql("UPDATE payments SET refunded_amount = :refunded, status = :status, updated_at = now() WHERE id = :id")
                .param("id", id)
                .param("refunded", refundedAmount)
                .param("status", status.name())
                .update();
    }

    public Optional<Payment> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE id = :id")
                .param("id", id)
                .query(PaymentRepository::map)
                .optional();
    }

    public List<Payment> search(String product, PaymentStatus status, int limit, int offset) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM payments
                        WHERE (CAST(:product AS text) IS NULL OR product = :product)
                          AND (CAST(:status AS text) IS NULL OR status = :status)
                        ORDER BY provider_created_at DESC, id
                        LIMIT :limit OFFSET :offset""")
                .param("product", product)
                .param("status", status == null ? null : status.name())
                .param("limit", limit)
                .param("offset", offset)
                .query(PaymentRepository::map)
                .list();
    }

    public List<Payment> findByProviderIds(String provider, Collection<String> providerPaymentIds) {
        if (providerPaymentIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE provider = :provider AND provider_payment_id IN (:ids)")
                .param("provider", provider)
                .param("ids", providerPaymentIds)
                .query(PaymentRepository::map)
                .list();
    }

    /** Payments the provider should have charged in the window (used to find MISSING_AT_PROVIDER). */
    public List<Payment> findChargedBetween(String provider, Instant from, Instant to) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM payments
                        WHERE provider = :provider AND status <> 'FAILED'
                          AND provider_created_at >= :from AND provider_created_at <= :to""")
                .param("provider", provider)
                .param("from", from.atOffset(ZoneOffset.UTC))
                .param("to", to.atOffset(ZoneOffset.UTC))
                .query(PaymentRepository::map)
                .list();
    }

    private static Payment map(ResultSet rs, int rowNum) throws SQLException {
        return new Payment(
                rs.getObject("id", UUID.class),
                rs.getString("provider"),
                rs.getString("provider_payment_id"),
                rs.getString("provider_charge_id"),
                rs.getString("product"),
                rs.getString("currency"),
                rs.getLong("amount"),
                rs.getLong("refunded_amount"),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getObject("provider_created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
