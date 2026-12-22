package com.tomato.live.support;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs webhook bodies the way SPEC.md's mock provider does: {@code X-Signature: t=<unix seconds>,v1=<hex>}
 * where v1 is HMAC-SHA256(secret, "<t>.<raw body>"). Built on javax.crypto directly so the app's own
 * verifier is not the thing checking itself.
 */
public final class WebhookSigner {

    /** The secret SPEC.md says the deployment uses; tests run with it too. */
    public static final String TEST_SECRET = "whsec_aiopen_r2_test";
    public static final String HEADER = "X-Signature";

    private static final String HMAC_SHA256 = "HmacSHA256";

    private WebhookSigner() {}

    public static String header(String secret, long unixSeconds, byte[] body) {
        return "t=" + unixSeconds + ",v1=" + hex(secret, unixSeconds, body);
    }

    public static String header(String secret, long unixSeconds, String body) {
        return header(secret, unixSeconds, body.getBytes(StandardCharsets.UTF_8));
    }

    public static String hex(String secret, long unixSeconds, byte[] body) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            mac.update((unixSeconds + ".").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign test webhook", e);
        }
    }
}
