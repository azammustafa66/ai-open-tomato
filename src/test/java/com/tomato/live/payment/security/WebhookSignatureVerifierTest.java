package com.tomato.live.payment.security;

import static com.tomato.live.support.WebhookSigner.TEST_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;


import com.tomato.live.common.exception.ApiException;
import com.tomato.live.support.WebhookSigner;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class WebhookSignatureVerifierTest {

    private static final long NOW = 1_800_000_000L;
    private static final byte[] BODY =
            "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"x\",\"amount\":10.00}}"
                    .getBytes(StandardCharsets.UTF_8);

    private final WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
            TEST_SECRET.getBytes(StandardCharsets.UTF_8), Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC));

    private static String signed(long t) {
        return WebhookSigner.header(TEST_SECRET, t, BODY);
    }

    private ApiException rejected(String header, byte[] body) {
        ApiException e = catchThrowableOfType(ApiException.class, () -> verifier.verify(header, body));
        assertThat(e).as("expected a 401 for header %s", header).isNotNull();
        assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(e.code()).isEqualTo("INVALID_SIGNATURE");
        return e;
    }

    /**
     * Fixed vector shared with simulator/tests/test_signing.py (computed independently with
     * {@code openssl dgst -sha256 -hmac}), so the simulator and the server cannot drift apart.
     */
    static final String KNOWN_VECTOR_HEX = "addcbf3aa09565b46ad700e83a0f34be309fb728150121484d7bae545527c8b2";

    @Test
    void acceptsTheKnownVectorSharedWithTheSimulator() {
        assertThat(WebhookSigner.hex(TEST_SECRET, NOW, BODY)).isEqualTo(KNOWN_VECTOR_HEX);
        assertThatCode(() -> verifier.verify("t=" + NOW + ",v1=" + KNOWN_VECTOR_HEX, BODY))
                .doesNotThrowAnyException();
    }

    @Test
    void acceptsAFreshCorrectSignature() {
        assertThatCode(() -> verifier.verify(signed(NOW), BODY)).doesNotThrowAnyException();
    }

    @Test
    void acceptsTimestampsExactlyAtTheToleranceEdges() {
        assertThatCode(() -> verifier.verify(signed(NOW - 300), BODY)).doesNotThrowAnyException();
        assertThatCode(() -> verifier.verify(signed(NOW + 300), BODY)).doesNotThrowAnyException();
    }

    @Test
    void rejectsAStaleTimestamp() {
        assertThat(rejected(signed(NOW - 301), BODY).getMessage()).contains("tolerance");
    }

    @Test
    void rejectsAFutureTimestamp() {
        assertThat(rejected(signed(NOW + 301), BODY).getMessage()).contains("tolerance");
    }

    @Test
    void rejectsASignatureMadeWithAnotherSecret() {
        String header = WebhookSigner.header("whsec_someone_else", NOW, BODY);
        assertThat(rejected(header, BODY).getMessage()).contains("does not match");
    }

    @Test
    void rejectsATamperedBody() {
        byte[] tampered = new String(BODY, StandardCharsets.UTF_8).replace("10.00", "1.00")
                .getBytes(StandardCharsets.UTF_8);
        rejected(signed(NOW), tampered);
    }

    @Test
    void rejectsAReSignedTimestampWithTheOldSignature() {
        String original = signed(NOW - 10);
        String moved = original.replace("t=" + (NOW - 10), "t=" + NOW);
        rejected(moved, BODY);
    }

    @Test
    void rejectsAForgedSignatureOfTheRightLength() {
        rejected("t=" + NOW + ",v1=" + "ab".repeat(32), BODY);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsAMissingHeader(String header) {
        assertThat(rejected(header, BODY).getMessage()).contains("missing");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "garbage",
            "t=,v1=",
            "v1=abc",
            "t=1800000000",
            "t=abc,v1=00",
            "t=-5,v1=00",
            "t=99999999999999999999999,v1=00",
            "t=1800000000,t=1800000000,v1=00",
            "t=1800000000,v1=zz",
            "t=1800000000,v1=abcd",
            "t=1800000000;v1=00",
            "t=1800000000,v1",
    })
    void rejectsAMalformedHeader(String header) {
        rejected(header, BODY);
    }

    @Test
    void malformedHeadersSayMalformed() {
        assertThat(rejected("garbage", BODY).getMessage()).contains("malformed");
    }

    @Test
    void acceptsWhenAnyOfSeveralV1SignaturesMatches() {
        String header = "t=" + NOW + ",v1=" + "00".repeat(32) + ",v1=" + WebhookSigner.hex(TEST_SECRET, NOW, BODY);
        assertThatCode(() -> verifier.verify(header, BODY)).doesNotThrowAnyException();
    }

    @Test
    void ignoresUnknownKeysAndSurroundingSpaces() {
        String header = " t=" + NOW + " , v0=deadbeef , v1=" + WebhookSigner.hex(TEST_SECRET, NOW, BODY) + " ";
        assertThatCode(() -> verifier.verify(header, BODY)).doesNotThrowAnyException();
    }

    @Test
    void acceptsUpperCaseHex() {
        String header = "t=" + NOW + ",v1=" + WebhookSigner.hex(TEST_SECRET, NOW, BODY).toUpperCase();
        assertThatCode(() -> verifier.verify(header, BODY)).doesNotThrowAnyException();
    }

    @Test
    void signsTheExactRawBytesIncludingWhitespace() {
        byte[] spaced = "{ \"id\" : \"evt_1\" }\n".getBytes(StandardCharsets.UTF_8);
        byte[] compact = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
        String header = WebhookSigner.header(TEST_SECRET, NOW, spaced);
        assertThatCode(() -> verifier.verify(header, spaced)).doesNotThrowAnyException();
        rejected(header, compact);
    }

    @Test
    void anEmptyOrAbsentBodyIsVerifiedAsZeroBytes() {
        byte[] empty = new byte[0];
        String header = WebhookSigner.header(TEST_SECRET, NOW, empty);
        assertThatCode(() -> verifier.verify(header, empty)).doesNotThrowAnyException();
        assertThatCode(() -> verifier.verify(header, null)).doesNotThrowAnyException();
    }
}
