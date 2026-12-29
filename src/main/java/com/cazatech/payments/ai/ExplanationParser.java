package com.cazatech.payments.ai;

import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the model's text into an {@link Explanation}, or rejects it. Strict on purpose: the
 * answer must be exactly one JSON object with the expected fields, and every value must pass
 * the checks below. Nothing is guessed or repaired.
 */
final class ExplanationParser {

    static final int MAX_SUMMARY = 600;
    static final int MAX_ACTIONS = 5;
    static final int MAX_ACTION = 240;

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private ExplanationParser() {
    }

    static Explanation parse(String text) {
        if (text == null || text.isBlank()) {
            throw new InvalidExplanationException("the answer is empty");
        }
        Explanation explanation;
        try {
            explanation = MAPPER.readValue(text.strip(), Explanation.class);
        } catch (JacksonException e) {
            throw new InvalidExplanationException("the answer is not the expected JSON object");
        }
        validate(explanation);
        return explanation;
    }

    private static void validate(Explanation e) {
        if (e.summary() == null || e.summary().isBlank()) {
            throw new InvalidExplanationException("summary is missing");
        }
        if (e.summary().length() > MAX_SUMMARY) {
            throw new InvalidExplanationException("summary is too long");
        }
        if (e.likelyCause() == null) {
            throw new InvalidExplanationException("likelyCause is missing or not a known cause");
        }
        if (e.confidence() == null) {
            throw new InvalidExplanationException("confidence is missing");
        }
        List<String> actions = e.suggestedActions();
        if (actions == null || actions.isEmpty() || actions.size() > MAX_ACTIONS) {
            throw new InvalidExplanationException("suggestedActions must have 1 to " + MAX_ACTIONS + " items");
        }
        for (String action : actions) {
            if (action == null || action.isBlank() || action.length() > MAX_ACTION) {
                throw new InvalidExplanationException("a suggested action is empty or too long");
            }
        }
    }
}
