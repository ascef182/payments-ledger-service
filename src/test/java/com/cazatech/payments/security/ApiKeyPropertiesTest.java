package com.cazatech.payments.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ApiKeyPropertiesTest {

    private static final String HASH = "a".repeat(64);

    @Test
    void parsesEntries() {
        var keys = new ApiKeyProperties("demo|payments:read|" + HASH + "; ops|payments:read,payments:write|" + HASH).parsed();
        assertThat(keys).hasSize(2);
        assertThat(keys.get(1).name()).isEqualTo("ops");
        assertThat(keys.get(1).scopes()).containsExactlyInAnyOrder("payments:read", "payments:write");
    }

    @Test
    void emptyConfigMeansNoKeys() {
        assertThat(new ApiKeyProperties(null).parsed()).isEmpty();
        assertThat(new ApiKeyProperties(" ").parsed()).isEmpty();
    }

    @Test
    void rejectsMalformedEntriesWithoutEchoingTheHash() {
        assertThatThrownBy(() -> new ApiKeyProperties("demo|" + HASH).parsed())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(HASH);
        assertThatThrownBy(() -> new ApiKeyProperties("demo|payments:read|abcd").parsed())
                .isInstanceOf(IllegalStateException.class);
    }
}
