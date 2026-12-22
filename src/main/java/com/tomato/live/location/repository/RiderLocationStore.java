package com.tomato.live.location.repository;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.RiderPosition;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisGeoCommands.DistanceUnit;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoSearchCommandArgs;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Rider positions live only in Redis: {@code riders:geo} (GEO set, member = rider id) and
 * {@code riders:last_seen} (sorted set, score = epoch ms of the last ping). A ping is never a Postgres write.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@NamedInterface("api")
public class RiderLocationStore {

    public static final String GEO_KEY = "riders:geo";
    public static final String LAST_SEEN_KEY = "riders:last_seen";
    /** Pub/sub channel for live position fan-out (Phase 7). */
    public static final String LOCATION_CHANNEL = "rider-loc";
    /** Redis GEO cannot index latitudes beyond this (Web Mercator limit). */
    public static final double MAX_GEO_LATITUDE = 85.05112878;

    private static final byte[] GEO_KEY_BYTES = bytes(GEO_KEY);
    private static final byte[] LAST_SEEN_KEY_BYTES = bytes(LAST_SEEN_KEY);
    private static final byte[] LOCATION_CHANNEL_BYTES = bytes(LOCATION_CHANNEL);

    /** One hit of a radius search, before the freshness filter. */
    public record GeoHit(UUID riderId, double distanceMeters) {}

    /** The {@code rider-loc} message, snake_case like the rest of the API. */
    record LocationMessage(UUID riderId, double lat, double lng, long at) {}

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    /** Bulk placement (eval seeding): GEOADD + ZADD per rider, one pipeline, no PUBLISH. */
    public void recordAll(List<RiderPosition> positions, Instant at) {
        if (positions.isEmpty()) {
            return;
        }
        redis.executePipelined((RedisCallback<Object>) connection -> {
            positions.forEach(p -> write(connection, p, at));
            return null;
        });
    }

    /** GEOPOS riders:geo: the rider's last known position, empty when the rider has none (never pinged or offline). */
    public Optional<GeoPoint> positionOf(UUID riderId) {
        List<Point> points = redis.opsForGeo().position(GEO_KEY, riderId.toString());
        if (points == null || points.isEmpty() || points.getFirst() == null) {
            return Optional.empty();
        }
        Point point = points.getFirst();
        return Optional.of(new GeoPoint(point.getY(), point.getX()));
    }

    /** One ping: GEOADD + ZADD + PUBLISH rider-loc, pipelined. */
    public void record(RiderPosition position, Instant at) {
        byte[] message = json.writeValueAsBytes(new LocationMessage(
                position.riderId(), position.point().lat(), position.point().lng(), at.toEpochMilli()));
        redis.executePipelined((RedisCallback<Object>) connection -> {
            write(connection, position, at);
            connection.publish(LOCATION_CHANNEL_BYTES, message);
            return null;
        });
    }

    /** GEOSEARCH FROMLONLAT BYRADIUS m ASC COUNT n WITHDIST. */
    public List<GeoHit> nearest(GeoPoint center, double radiusMeters, int count) {
        var results = redis.opsForGeo().search(GEO_KEY,
                GeoReference.fromCoordinate(center.lng(), center.lat()),
                new Distance(radiusMeters, DistanceUnit.METERS),
                GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().sortAscending().limit(count));
        if (results == null) {
            return List.of();
        }
        return results.getContent().stream().map(RiderLocationStore::toHit).toList();
    }

    /** ZMSCORE: one entry per id, in order; null when the rider has no last-seen score. */
    public List<Double> lastSeenMillis(List<UUID> riderIds) {
        if (riderIds.isEmpty()) {
            return List.of();
        }
        List<Double> scores = redis.opsForZSet().score(LAST_SEEN_KEY, riderIds.stream().map(UUID::toString).toArray());
        return scores == null ? List.of() : scores;
    }

    /** ZRANGEBYSCORE riders:last_seen -inf cutoff (inclusive). */
    public Set<String> seenAtOrBefore(long cutoffMillis) {
        Set<String> members = redis.opsForZSet().rangeByScore(LAST_SEEN_KEY, Double.NEGATIVE_INFINITY, cutoffMillis);
        return members == null ? Set.of() : members;
    }

    /** ZREM the riders from both keys, pipelined. */
    public void remove(Collection<String> riderIds) {
        if (riderIds.isEmpty()) {
            return;
        }
        byte[][] members = riderIds.stream().map(RiderLocationStore::bytes).toArray(byte[][]::new);
        redis.executePipelined((RedisCallback<Object>) connection -> {
            connection.zSetCommands().zRem(GEO_KEY_BYTES, members);
            connection.zSetCommands().zRem(LAST_SEEN_KEY_BYTES, members);
            return null;
        });
    }

    private static void write(RedisConnection connection, RiderPosition position, Instant at) {
        byte[] member = bytes(position.riderId().toString());
        connection.geoCommands().geoAdd(GEO_KEY_BYTES, new Point(position.point().lng(), position.point().lat()), member);
        connection.zSetCommands().zAdd(LAST_SEEN_KEY_BYTES, at.toEpochMilli(), member);
    }

    private static GeoHit toHit(GeoResult<GeoLocation<String>> result) {
        return new GeoHit(UUID.fromString(result.getContent().getName()), result.getDistance().getValue());
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
