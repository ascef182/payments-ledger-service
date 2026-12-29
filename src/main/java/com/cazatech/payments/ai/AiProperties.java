package com.cazatech.payments.ai;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for the AI explanations. Off by default: every call costs money.
 *
 * <p>The API key is not here. Spring AI reads {@code ANTHROPIC_API_KEY} from the environment, so the
 * secret never appears in configuration files.
 */
@ConfigurationProperties("app.ai")
public record AiProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("claude-opus-5-6") String model,
        @DefaultValue("50") int dailyLimit,
        @DefaultValue("2000") int maxTokens,
        @DefaultValue("30s") Duration timeout) {
}
