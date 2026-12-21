package com.tomato.live.location;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Rider positions live only in Redis, never one Postgres row per ping:
 * {@value #GEO_KEY} (GEOADD, for nearest-rider GEOSEARCH) and {@value #LAST_SEEN_KEY} (ZADD, score =
 * epoch millis, for the 60 s offline rule). Phase 5 adds the ping endpoint and the offline sweeper.
 */
@Service
public class RiderLocationStore {

    static final String GEO_KEY = "riders:geo";
    static final String LAST_SEEN_KEY = "riders:last_seen";
    private static final byte[] GEO_KEY_BYTES = GEO_KEY.getBytes(StandardCharsets.UTF_8);
    private static final byte[] LAST_SEEN_KEY_BYTES = LAST_SEEN_KEY.getBytes(StandardCharsets.UTF_8);

    private final StringRedisTemplate redis;

    RiderLocationStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Records every position as seen at {@code at}, in one pipelined round trip. */
    public void recordAll(List<RiderPosition> positions, Instant at) {
        if (positions.isEmpty()) {
            return;
        }
        double seenAtMillis = at.toEpochMilli();
        redis.executePipelined((RedisCallback<Object>) connection -> {
            for (RiderPosition p : positions) {
                byte[] member = p.riderId().toString().getBytes(StandardCharsets.UTF_8);
                connection.geoCommands().geoAdd(GEO_KEY_BYTES, new Point(p.point().lng(), p.point().lat()), member);
                connection.zSetCommands().zAdd(LAST_SEEN_KEY_BYTES, seenAtMillis, member);
            }
            return null;
        });
    }
}
