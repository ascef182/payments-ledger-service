package com.cazatech.payments.webhook;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class StripeSignatureVerifierTest {

    private static final String SECRET = "whsec_unit";
    private static final Instant NOW = Instant.parse("2026-12-29T12:00:00Z");
    private static final String PAYLOAD = "{\"id\":\"evt_1\",\"type\":\"payment_intent.succeeded\"}";

    private final StripeSignatureVerifier verifier = verifier(List.of(SECRET));

    private static StripeSignatureVerifier verifier(List<String> secrets) {
        return new StripeSignatureVerifier(new StripeProperties(secrets, Duration.ofMinutes(5)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void acceptsAValidSignature() {
        String header = StripeSignatureVerifier.sign(PAYLOAD, SECRET, NOW.getEpochSecond());
        assertThatCode(() -> verifier.verify(PAYLOAD, header)).doesNotThrowAnyException();
    }

    @Test
    void rejectsATamperedPayload() {
        String header = StripeSignatureVerifier.sign(PAYLOAD, SECRET, NOW.getEpochSecond());
        assertThatThrownBy(() -> verifier.verify(PAYLOAD.replace("evt_1", "evt_2"), header))
                .isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void rejectsASignatureMadeWithAnotherSecret() {
        String header = StripeSignatureVerifier.sign(PAYLOAD, "whsec_attacker", NOW.getEpochSecond());
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, header)).isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void rejectsAReplayOutsideTheTolerance() {
        long sixMinutesAgo = NOW.minus(Duration.ofMinutes(6)).getEpochSecond();
        String header = StripeSignatureVerifier.sign(PAYLOAD, SECRET, sixMinutesAgo);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, header))
                .isInstanceOf(InvalidSignatureException.class)
                .hasMessageContaining("tolerance");
    }

    @Test
    void acceptsAnyOfSeveralV1SignaturesAsStripeSendsDuringSecretRolls() {
        String good = StripeSignatureVerifier.sign(PAYLOAD, SECRET, NOW.getEpochSecond());
        String header = "t=" + NOW.getEpochSecond() + ",v1=" + "00".repeat(32) + "," + good.substring(good.indexOf("v1="));
        assertThatCode(() -> verifier.verify(PAYLOAD, header)).doesNotThrowAnyException();
    }

    @Test
    void acceptsTheOldSecretDuringOurOwnRotation() {
        var rotating = verifier(List.of("whsec_new", SECRET));
        String header = StripeSignatureVerifier.sign(PAYLOAD, SECRET, NOW.getEpochSecond());
        assertThatCode(() -> rotating.verify(PAYLOAD, header)).doesNotThrowAnyException();
    }

    @Test
    void rejectsMissingOrMalformedHeaders() {
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, null)).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, "")).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, "v1=abcd")).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, "t=" + NOW.getEpochSecond()))
                .isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, "t=abc,v1=00")).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, "t=" + NOW.getEpochSecond() + ",v1=not-hex"))
                .isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void refusesToStartWithoutASecret() {
        assertThatThrownBy(() -> verifier(List.of(" ")))
                .isInstanceOf(IllegalStateException.class);
    }
}
