package com.tomato.live.ratelimit.model;

import io.github.bucket4j.BucketConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.modulith.NamedInterface;

/**
 * The token buckets: a burst of {@code capacity}, refilled greedily at {@code refillTokens} per
 * {@code refillPeriod}. Each subject (user id, client IP or email) gets its own bucket in Redis.
 */
@NamedInterface("api")
public enum RateLimitPlan {

    /** Any signed-in user: 50 at once, then 10 a second. */
    USER("user", 50, 10, Duration.ofSeconds(1)),
    /** Registrations per client IP: 20 a minute. */
    REGISTER("register", 20, 20, Duration.ofMinutes(1)),
    /** Login tries per email: 5, then 1 more every 3 minutes. */
    LOGIN("login", 5, 1, Duration.ofMinutes(3));

    private static final String KEY_PREFIX = "rate-limit:";
    /** Hex characters of the SHA-256 kept in a key: 128 bits, so collisions never matter. */
    private static final int KEY_HASH_LENGTH = 32;

    private final String keyName;
    private final long capacity;
    private final long refillTokens;
    private final Duration refillPeriod;

    RateLimitPlan(String keyName, long capacity, long refillTokens, Duration refillPeriod) {
        this.keyName = keyName;
        this.capacity = capacity;
        this.refillTokens = refillTokens;
        this.refillPeriod = refillPeriod;
    }

    /** A new configuration for this plan's bucket. */
    public BucketConfiguration configuration() {
        return BucketConfiguration.builder()
                .addLimit(limit -> limit.capacity(capacity).refillGreedy(refillTokens, refillPeriod))
                .build();
    }

    /**
     * The Redis key of a subject's bucket. The subject is hashed, so Redis never holds an email or IP and
     * a subject of any length makes a key of fixed length.
     */
    public String key(String subject) {
        return KEY_PREFIX + keyName + ":" + sha256Prefix(subject);
    }

    private static String sha256Prefix(String subject) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, KEY_HASH_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every JVM", e);
        }
    }
}
