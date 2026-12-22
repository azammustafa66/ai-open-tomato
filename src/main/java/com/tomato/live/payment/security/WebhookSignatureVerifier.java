package com.tomato.live.payment.security;

import com.tomato.live.common.exception.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;

/**
 * Checks {@code X-Signature: t=<unix seconds>,v1=<hex>} against HMAC-SHA256(secret, "<t>.<raw body bytes>").
 * Pure: no I/O, the clock is injected. Header rules: exactly one {@code t} (digits only), one or more
 * {@code v1} (64 hex digits, any case; any one may match), other keys ignored, spaces around parts trimmed.
 * The timestamp must be within {@link #TOLERANCE_SECONDS} of now, either way. Every failure is a 401
 * {@code INVALID_SIGNATURE} whose detail says which check failed.
 */
public final class WebhookSignatureVerifier {

    static final long TOLERANCE_SECONDS = 300;
    static final String INVALID_SIGNATURE = "INVALID_SIGNATURE";

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{1,18}");
    private static final Pattern V1_HEX = Pattern.compile("[0-9a-fA-F]{64}");
    private static final byte[] EMPTY = new byte[0];

    private final SecretKeySpec key;
    private final Clock clock;

    public WebhookSignatureVerifier(byte[] secret, Clock clock) {
        if (secret == null || secret.length == 0) {
            throw new IllegalArgumentException("webhook secret must not be empty");
        }
        this.key = new SecretKeySpec(secret, HMAC_SHA256);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Returns normally only for a fresh, correctly signed body; a null body is verified as zero bytes. */
    public void verify(String header, byte[] body) {
        if (header == null || header.isBlank()) {
            throw invalid("X-Signature header is missing");
        }
        Signature signature = parse(header);
        long now = clock.instant().getEpochSecond();
        if (Math.abs(now - signature.timestamp()) > TOLERANCE_SECONDS) {
            throw invalid("X-Signature timestamp is outside the " + TOLERANCE_SECONDS + " second tolerance");
        }
        byte[] expected = hmac(signature.timestamp(), body == null ? EMPTY : body);
        boolean matched = false;
        for (byte[] candidate : signature.v1()) {
            matched |= MessageDigest.isEqual(expected, candidate);
        }
        if (!matched) {
            throw invalid("X-Signature does not match the request body");
        }
    }

    private record Signature(long timestamp, List<byte[]> v1) {
    }

    private static Signature parse(String header) {
        Long timestamp = null;
        List<byte[]> v1 = new ArrayList<>();
        for (String part : header.split(",", -1)) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0) {
                throw malformed();
            }
            String name = trimmed.substring(0, eq).trim();
            String value = trimmed.substring(eq + 1).trim();
            if (name.equals("t")) {
                if (timestamp != null || !TIMESTAMP.matcher(value).matches()) {
                    throw malformed();
                }
                timestamp = Long.parseLong(value);
            } else if (name.equals("v1")) {
                if (!V1_HEX.matcher(value).matches()) {
                    throw malformed();
                }
                v1.add(HexFormat.of().parseHex(value));
            }
        }
        if (timestamp == null || v1.isEmpty()) {
            throw malformed();
        }
        return new Signature(timestamp, List.copyOf(v1));
    }

    private byte[] hmac(long timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(key);
            mac.update((timestamp + ".").getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }

    private static ApiException malformed() {
        return invalid("X-Signature header is malformed: expected t=<unix seconds>,v1=<64 hex digits>");
    }

    private static ApiException invalid(String detail) {
        return new ApiException(HttpStatus.UNAUTHORIZED, INVALID_SIGNATURE, detail);
    }
}
