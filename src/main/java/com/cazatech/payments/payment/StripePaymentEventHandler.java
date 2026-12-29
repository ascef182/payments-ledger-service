package com.cazatech.payments.payment;

import static com.cazatech.payments.ledger.AccountType.ASSET;
import static com.cazatech.payments.ledger.AccountType.CONTRA_REVENUE;
import static com.cazatech.payments.ledger.AccountType.REVENUE;

import com.cazatech.payments.common.MoneyAmounts;
import com.cazatech.payments.inbox.InboxEvent;
import com.cazatech.payments.inbox.PermanentProcessingException;
import com.cazatech.payments.inbox.ProcessingOutcome;
import com.cazatech.payments.inbox.ProviderEventHandler;
import com.cazatech.payments.inbox.RetryableProcessingException;
import com.cazatech.payments.ledger.Accounts;
import com.cazatech.payments.ledger.JournalEntryRequest;
import com.cazatech.payments.ledger.LedgerLine;
import com.cazatech.payments.ledger.LedgerService;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Applies the Stripe events this service cares about:
 * <ul>
 *   <li>{@code payment_intent.succeeded}: record the payment, debit Stripe balance, credit revenue</li>
 *   <li>{@code payment_intent.payment_failed}: record the failed attempt, no money moves</li>
 *   <li>{@code charge.refunded}: book the newly refunded part against the refunds account</li>
 * </ul>
 * Everything else is acknowledged and ignored.
 */
@Component
class StripePaymentEventHandler implements ProviderEventHandler {

    static final String PROVIDER = "stripe";

    private final ObjectMapper objectMapper;
    private final PaymentRepository payments;
    private final LedgerService ledger;
    private final ProductProperties products;

    StripePaymentEventHandler(ObjectMapper objectMapper, PaymentRepository payments, LedgerService ledger,
                              ProductProperties products) {
        this.objectMapper = objectMapper;
        this.payments = payments;
        this.ledger = ledger;
        this.products = products;
    }

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public ProcessingOutcome handle(InboxEvent event) {
        JsonNode object = parse(event).path("data").path("object");
        try {
            return switch (event.eventType()) {
                case "payment_intent.succeeded" -> paymentSucceeded(event, object);
                case "payment_intent.payment_failed" -> paymentFailed(object);
                case "charge.refunded" -> chargeRefunded(event, object);
                default -> ProcessingOutcome.IGNORED;
            };
        } catch (IllegalArgumentException e) {
            // Bad data (unknown currency, negative amount...) will not fix itself on retry.
            throw new PermanentProcessingException(e.getMessage(), e);
        }
    }

    private ProcessingOutcome paymentSucceeded(InboxEvent event, JsonNode pi) {
        String paymentIntentId = required(pi, "id");
        String currency = MoneyAmounts.currencyCode(required(pi, "currency"));
        long amount = pi.has("amount_received") ? pi.path("amount_received").asLong() : pi.path("amount").asLong();
        String chargeId = textOrNull(pi.path("latest_charge"));
        Instant createdAt = Instant.ofEpochSecond(pi.path("created").asLong(event.receivedAt().getEpochSecond()));

        Payment payment = payments.findForUpdate(PROVIDER, paymentIntentId)
                .or(() -> payments.insert(PROVIDER, paymentIntentId, chargeId,
                        products.resolve(textOrNull(pi.path("metadata").path("product"))),
                        currency, amount, PaymentStatus.SUCCEEDED, createdAt))
                .or(() -> payments.findForUpdate(PROVIDER, paymentIntentId))
                .orElseThrow();

        if (payment.status() == PaymentStatus.FAILED) {
            // An earlier attempt failed, this one went through.
            payments.markSucceeded(payment.id(), chargeId, amount);
        }

        var result = ledger.post(new JournalEntryRequest(
                "stripe:payment_intent:" + paymentIntentId + ":succeeded",
                "Payment " + paymentIntentId + " received for " + payment.product(),
                payment.id(),
                event.id(),
                createdAt,
                List.of(
                        LedgerLine.debit(Accounts.STRIPE_BALANCE, ASSET, currency, amount),
                        LedgerLine.credit(Accounts.revenue(payment.product()), REVENUE, currency, amount))));
        return result.created() ? ProcessingOutcome.APPLIED : ProcessingOutcome.IGNORED;
    }

    private ProcessingOutcome paymentFailed(JsonNode pi) {
        String paymentIntentId = required(pi, "id");
        if (payments.findForUpdate(PROVIDER, paymentIntentId).isPresent()) {
            // Either already recorded as failed, or a later attempt succeeded: nothing to change.
            return ProcessingOutcome.IGNORED;
        }
        payments.insert(PROVIDER, paymentIntentId, textOrNull(pi.path("latest_charge")),
                products.resolve(textOrNull(pi.path("metadata").path("product"))),
                MoneyAmounts.currencyCode(required(pi, "currency")), pi.path("amount").asLong(),
                PaymentStatus.FAILED, Instant.ofEpochSecond(pi.path("created").asLong()));
        return ProcessingOutcome.APPLIED;
    }

    /**
     * {@code amount_refunded} on the charge is cumulative. We book only the difference from
     * what we already booked, so duplicated or out-of-order refund events are harmless.
     */
    private ProcessingOutcome chargeRefunded(InboxEvent event, JsonNode charge) {
        String paymentIntentId = required(charge, "payment_intent");
        long totalRefunded = charge.path("amount_refunded").asLong();
        Payment payment = payments.findForUpdate(PROVIDER, paymentIntentId)
                .orElseThrow(() -> new RetryableProcessingException(
                        "payment " + paymentIntentId + " not recorded yet; refund will be retried"));
        if (payment.status() == PaymentStatus.FAILED) {
            throw new PermanentProcessingException("refund for failed payment " + paymentIntentId);
        }
        if (totalRefunded > payment.amount()) {
            throw new PermanentProcessingException("refunded " + totalRefunded + " is above the payment amount "
                    + payment.amount() + " for " + paymentIntentId);
        }
        long delta = totalRefunded - payment.refundedAmount();
        if (delta <= 0) {
            return ProcessingOutcome.IGNORED;
        }
        String currency = payment.currency();
        ledger.post(new JournalEntryRequest(
                "stripe:payment_intent:" + paymentIntentId + ":refunded-total:" + totalRefunded,
                "Refund of " + delta + " on " + paymentIntentId + " (total refunded " + totalRefunded + ")",
                payment.id(),
                event.id(),
                Instant.ofEpochSecond(parse(event).path("created").asLong(event.receivedAt().getEpochSecond())),
                List.of(
                        LedgerLine.debit(Accounts.refunds(payment.product()), CONTRA_REVENUE, currency, delta),
                        LedgerLine.credit(Accounts.STRIPE_BALANCE, ASSET, currency, delta))));
        PaymentStatus status = totalRefunded == payment.amount() ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED;
        payments.updateRefunded(payment.id(), totalRefunded, status);
        return ProcessingOutcome.APPLIED;
    }

    private JsonNode parse(InboxEvent event) {
        try {
            return objectMapper.readTree(event.payload());
        } catch (JacksonException e) {
            throw new PermanentProcessingException("stored payload is not valid JSON", e);
        }
    }

    private static String required(JsonNode node, String field) {
        String value = textOrNull(node.path(field));
        if (value == null) {
            throw new IllegalArgumentException("field '" + field + "' is missing");
        }
        return value;
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String text = node.isString() ? node.asString() : node.path("id").asString(null);
        return text == null || text.isBlank() ? null : text;
    }
}
