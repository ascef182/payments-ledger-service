package com.cazatech.payments.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class InboxPropertiesTest {

    private final InboxProperties props = new InboxProperties(true, true, Duration.ofSeconds(1), 10, 8,
            Duration.ofSeconds(5), Duration.ofMinutes(1));

    @Test
    void backoffDoublesAndIsCapped() {
        assertThat(props.backoffFor(1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(props.backoffFor(2)).isEqualTo(Duration.ofSeconds(10));
        assertThat(props.backoffFor(4)).isEqualTo(Duration.ofSeconds(40));
        assertThat(props.backoffFor(5)).isEqualTo(Duration.ofMinutes(1));
        assertThat(props.backoffFor(100)).isEqualTo(Duration.ofMinutes(1));
    }
}
