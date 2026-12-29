package com.cazatech.payments.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Verifies the {@code Stripe-Signature} header.
 *
 * <p>Stripe signs {@code "<timestamp>.<raw body>"} with HMAC-SHA256 using the endpoint
 * secret and sends {@code t=<timestamp>,v1=<hex signature>[,v1=...]}. We:
 * <ol>
 *   <li>recompute the HMAC over the exact raw bytes (never over re-serialized JSON),</li>
 *   <li>compare in constant time, so the response time leaks nothing about the secret,</li>
 *   <li>reject timestamps outside the tolerance window, which blocks replayed requests.</li>
 * </ol>
 */
@Component
public class StripeSignatureVerifier {

    private static final String SCHEME = "v1";

    private final List<byte[]> secrets;
    private final Duration tolerance;
    private final Clock clock;

    public StripeSignatureVerifier(StripeProperties properties, Clock clock) {
        this.secrets = properties.webhookSecrets().stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> s.trim().getBytes(StandardCharsets.UTF_8))
                .toList();
        if (secrets.isEmpty()) {
            throw new IllegalStateException("app.stripe.webhook-secrets must contain at least one secret");
        }
        this.tolerance = properties.signatureTolerance();
        this.clock = clock;
    }

    public void verify(String payload, String header) {
        if (header == null || header.isBlank()) {
            throw new InvalidSignatureException("missing Stripe-Signature header");
        }
        long timestamp = -1;
        List<byte[]> candidates = new ArrayList<>();
        for (String part : header.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            if ("t".equals(kv[0])) {
                try {
                    timestamp = Long.parseLong(kv[1]);
                } catch (NumberFormatException e) {
                    throw new InvalidSignatureException("malformed timestamp");
                }
            } else if (SCHEME.equals(kv[0])) {
                try {
                    candidates.add(HexFormat.of().parseHex(kv[1]));
                } catch (IllegalArgumentException e) {
                    // Ignore a malformed signature; another v1 entry may still be valid.
                }
            }
        }
        if (timestamp < 0) {
            throw new InvalidSignatureException("no timestamp in header");
        }
        if (candidates.isEmpty()) {
            throw new InvalidSignatureException("no v1 signature in header");
        }

        Instant signedAt = Instant.ofEpochSecond(timestamp);
        Duration age = Duration.between(signedAt, clock.instant()).abs();
        if (age.compareTo(tolerance) > 0) {
            throw new InvalidSignatureException("timestamp outside tolerance (" + age.toSeconds() + "s)");
        }

        byte[] signedPayload = (timestamp + "." + payload).getBytes(StandardCharsets.UTF_8);
        for (byte[] secret : secrets) {
            byte[] expected = hmacSha256(secret, signedPayload);
            for (byte[] candidate : candidates) {
                if (MessageDigest.isEqual(expected, candidate)) {
                    return;
                }
            }
        }
        throw new InvalidSignatureException("no signature matched");
    }

    /** Builds a header the way Stripe does. Used by tests and the local test script. */
    public static String sign(String payload, String secret, long timestamp) {
        byte[] mac = hmacSha256(secret.getBytes(StandardCharsets.UTF_8),
                (timestamp + "." + payload).getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + "," + SCHEME + "=" + HexFormat.of().formatHex(mac);
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }
}
