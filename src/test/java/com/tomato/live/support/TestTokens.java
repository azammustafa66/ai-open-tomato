package com.tomato.live.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Hand-built HS256 tokens for negative auth tests: wrong secret, expired, bad claims, unsigned. Built with
 * Nimbus directly so the app's own {@code JwtService} is not the thing under test.
 */
public final class TestTokens {

    private static final long ONE_HOUR_SECONDS = 3_600;

    private TestTokens() {}

    /** Claims that the app accepts: {@code sub}, {@code role}, {@code actor_id}, {@code iat}, {@code exp}. */
    public static Map<String, Object> validClaims(String role, Instant now) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", UUID.randomUUID().toString());
        claims.put("role", role);
        claims.put("actor_id", UUID.randomUUID().toString());
        claims.put("iat", Date.from(now));
        claims.put("exp", Date.from(now.plusSeconds(ONE_HOUR_SECONDS)));
        return claims;
    }

    /** A copy of {@code claims} with {@code key} set to {@code value}, or removed when {@code value} is null. */
    public static Map<String, Object> with(Map<String, Object> claims, String key, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>(claims);
        if (value == null) {
            copy.remove(key);
        } else {
            copy.put(key, value);
        }
        return copy;
    }

    public static String sign(String secret, Map<String, Object> claims) {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claimsSet(claims));
        try {
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign test token", e);
        }
        return jwt.serialize();
    }

    /** {@code alg: none} with an empty signature: must never be accepted. */
    public static String unsigned(Map<String, Object> claims) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload = b64.encodeToString(claimsSet(claims).toString().getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".";
    }

    /** A validly signed token whose payload was swapped afterwards, so the signature no longer matches. */
    public static String tampered(String secret, Map<String, Object> claims, Map<String, Object> forgedClaims) {
        String[] good = sign(secret, claims).split("\\.");
        String[] forged = sign(secret, forgedClaims).split("\\.");
        return good[0] + "." + forged[1] + "." + good[2];
    }

    private static JWTClaimsSet claimsSet(Map<String, Object> claims) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder();
        claims.forEach(builder::claim);
        return builder.build();
    }
}
