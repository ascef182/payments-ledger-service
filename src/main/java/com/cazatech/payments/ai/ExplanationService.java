package com.cazatech.payments.ai;

import com.anthropic.models.messages.OutputConfig;
import com.cazatech.payments.ai.ExplanationRepository.Stored;
import com.cazatech.payments.common.NotFoundException;
import com.cazatech.payments.reconciliation.ReconciliationItem;
import com.cazatech.payments.reconciliation.ReconciliationReport;
import com.cazatech.payments.reconciliation.ReconciliationService;
import com.cazatech.payments.reconciliation.ReconciliationStatus;
import io.micrometer.core.instrument.MeterRegistry;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Explains why a reconciliation item is not MATCHED.
 *
 * <p>Order of checks: feature switch, item lookup, facts, cache, daily limit, model call, validation.
 * The model only writes text. Nothing here changes ledger data, and the facts are the only input.
 */
@Service
public class ExplanationService {

    private static final Logger log = LoggerFactory.getLogger(ExplanationService.class);

    private final AiProperties properties;
    private final ReconciliationService reconciliation;
    private final ExplanationRepository repository;
    private final ObjectProvider<ChatModel> chatModel;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meters;
    private final Clock clock;

    ExplanationService(AiProperties properties, ReconciliationService reconciliation,
                       ExplanationRepository repository, ObjectProvider<ChatModel> chatModel,
                       ObjectMapper objectMapper, MeterRegistry meters, Clock clock) {
        this.properties = properties;
        this.reconciliation = reconciliation;
        this.repository = repository;
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        this.meters = meters;
        this.clock = clock;
    }

    public ExplanationResponse explain(UUID runId, long itemId) {
        if (!properties.enabled()) {
            throw new AiDisabledException();
        }
        ReconciliationReport run = reconciliation.find(runId);
        ReconciliationItem item = run.items().stream()
                .filter(i -> i.id() != null && i.id() == itemId)
                .findFirst()
                .orElseThrow(() -> new NotFoundException("item " + itemId + " not found in reconciliation " + runId));
        if (item.status() == ReconciliationStatus.MATCHED) {
            throw new IllegalArgumentException("only items that are not MATCHED can be explained");
        }

        ExplanationFacts facts = ExplanationFactsBuilder.build(run.id(), run.periodFrom(), run.periodTo(), item,
                repository.inboxEventsFor(item.providerPaymentId()));
        String factsJson = writeJson(facts);
        String factsHash = sha256(ExplanationPrompt.VERSION + "\n" + factsJson);
        String model = properties.model();

        Optional<Stored> cached = repository.findAccepted(itemId, model, factsHash);
        if (cached.isPresent()) {
            record("cached");
            Stored hit = cached.get();
            return response(run.id(), itemId, model, true, readExplanation(hit.responseJson()), facts,
                    hit.inputTokens(), hit.outputTokens(), hit.createdAt());
        }

        Instant now = clock.instant();
        if (repository.countPaidCallsSince(startOfDayUtc(now)) >= properties.dailyLimit()) {
            record("quota_exceeded");
            throw new AiQuotaExceededException(properties.dailyLimit());
        }

        ChatResponse chat = callModel(factsJson);
        int inputTokens = tokens(chat, true);
        int outputTokens = tokens(chat, false);
        countTokens(model, inputTokens, outputTokens);

        String stopReason = chat.getResult().getMetadata().getFinishReason();
        String text = chat.getResult().getOutput().getText();
        String rejection = null;
        Explanation explanation = null;
        if ("refusal".equalsIgnoreCase(stopReason)) {
            rejection = "the model refused to answer";
        } else if ("max_tokens".equalsIgnoreCase(stopReason)) {
            rejection = "the answer was cut off at max_tokens";
        } else {
            try {
                explanation = ExplanationParser.parse(text);
            } catch (InvalidExplanationException e) {
                rejection = e.getMessage();
            }
        }

        if (rejection != null) {
            repository.saveRejected(itemId, model, factsHash, rejection, inputTokens, outputTokens);
            record("rejected");
            log.warn("AI explanation rejected item={} model={} reason={} inputTokens={} outputTokens={}",
                    itemId, model, rejection, inputTokens, outputTokens);
            throw new AiOutputException("the model's answer could not be used; no explanation was produced");
        }

        repository.saveAccepted(itemId, model, factsHash, writeJson(explanation), inputTokens, outputTokens);
        record("accepted");
        log.info("AI explanation item={} model={} inputTokens={} outputTokens={}",
                itemId, model, inputTokens, outputTokens);
        return response(run.id(), itemId, model, false, explanation, facts, inputTokens, outputTokens, now);
    }

    private ChatResponse callModel(String factsJson) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            throw new AiOutputException("no model is configured; set ANTHROPIC_API_KEY");
        }
        // Only sampling parameters are omitted (the model rejects them). Thinking stays adaptive, which is
        // the model's default; effort LOW keeps the thinking short so the answer fits in max tokens.
        AnthropicChatOptions options = AnthropicChatOptions.builder()
                .model(properties.model())
                .maxTokens(properties.maxTokens())
                .effort(OutputConfig.Effort.LOW)
                .build();
        Prompt prompt = new Prompt(List.of(new SystemMessage(ExplanationPrompt.SYSTEM), new UserMessage(factsJson)),
                options);
        try {
            return model.call(prompt);
        } catch (RuntimeException e) {
            // Log the exception type only: messages from the provider may echo request content.
            log.warn("AI model call failed: {}", e.getClass().getSimpleName());
            throw new AiOutputException("the model call failed; no explanation was produced");
        }
    }

    private void record(String outcome) {
        meters.counter("payments.ai.explanations", "outcome", outcome).increment();
    }

    private void countTokens(String model, int inputTokens, int outputTokens) {
        meters.counter("payments.ai.tokens", "direction", "input", "model", model).increment(inputTokens);
        meters.counter("payments.ai.tokens", "direction", "output", "model", model).increment(outputTokens);
    }

    private static int tokens(ChatResponse chat, boolean input) {
        var usage = chat.getMetadata() == null ? null : chat.getMetadata().getUsage();
        if (usage == null) {
            return 0;
        }
        Integer value = input ? usage.getPromptTokens() : usage.getCompletionTokens();
        return value == null ? 0 : value;
    }

    private static Instant startOfDayUtc(Instant now) {
        return now.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private static ExplanationResponse response(UUID runId, long itemId, String model, boolean cached,
                                                Explanation explanation, ExplanationFacts facts, int inputTokens,
                                                int outputTokens, Instant generatedAt) {
        return new ExplanationResponse(runId, itemId, model, cached, explanation, facts, inputTokens, outputTokens,
                generatedAt);
    }

    private String writeJson(Object value) {
        return objectMapper.writeValueAsString(value);
    }

    private Explanation readExplanation(String json) {
        return objectMapper.readValue(json, Explanation.class);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
