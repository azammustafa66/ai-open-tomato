package com.tomato.live.tracking.repository;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.order.model.OrderStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * All tracking state in Redis:
 * <ul>
 *   <li>{@code rider:{riderId}:active_orders}: SET of the rider's undelivered orders, read on every ping;</li>
 *   <li>{@code order:{orderId}:track}: HASH with what the ETA needs ({@code rider_id, status, restaurant_lat/lng,
 *       delivery_lat/lng} when there is a delivery point), so a ping never touches Postgres;</li>
 *   <li>{@code order:{orderId}:eta}: LIST of the ETAs of the order's last pings, newest first, at most five;</li>
 *   <li>channel {@code order:{orderId}}: every push to that order's streams, on every instance.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class TrackingStore {

    /** The track hash, parsed. {@code delivery} is null for a pickup order. */
    public record Route(UUID orderId, UUID riderId, OrderStatus status, GeoPoint restaurant, GeoPoint delivery) {}

    /** One message to publish, and the ETA it carries (null when none) for the order's ETA history. */
    public record Publication(UUID orderId, String message, Long etaSeconds) {

        public Publication(UUID orderId, String message) {
            this(orderId, message, null);
        }
    }

    /** ETA samples kept per order, newest first in Redis. */
    static final int ETA_HISTORY_SIZE = 5;
    /** An order's ETA history outlives a missed untrack by at most this long. */
    static final Duration ETA_HISTORY_TTL = Duration.ofHours(2);

    private static final String RIDER_ID = "rider_id";
    private static final String STATUS = "status";
    private static final String RESTAURANT_LAT = "restaurant_lat";
    private static final String RESTAURANT_LNG = "restaurant_lng";
    private static final String DELIVERY_LAT = "delivery_lat";
    private static final String DELIVERY_LNG = "delivery_lng";

    private final StringRedisTemplate redis;

    public static String activeOrdersKey(UUID riderId) {
        return "rider:" + riderId + ":active_orders";
    }

    public static String trackKey(UUID orderId) {
        return "order:" + orderId + ":track";
    }

    static String etaKey(UUID orderId) {
        return "order:" + orderId + ":eta";
    }

    public static String channel(UUID orderId) {
        return "order:" + orderId;
    }

    /** SADD to the rider's active set and (re)write the whole track hash. Needs a rider and a restaurant point. */
    public void track(TrackedOrder order) {
        Map<String, String> fields = trackFields(order);
        pipelined(ops -> {
            ops.opsForSet().add(activeOrdersKey(order.riderId()), order.id().toString());
            ops.delete(trackKey(order.id()));
            ops.opsForHash().putAll(trackKey(order.id()), fields);
        });
    }

    /** SREM from the rider's active set and DEL the track hash and the ETA history. */
    public void untrack(UUID orderId, UUID riderId) {
        pipelined(ops -> {
            ops.opsForSet().remove(activeOrdersKey(riderId), orderId.toString());
            ops.delete(trackKey(orderId));
            ops.delete(etaKey(orderId));
        });
    }

    /** SREM orders from the rider's active set (no hash is touched). */
    public void forget(UUID riderId, Collection<UUID> orderIds) {
        redis.opsForSet().remove(activeOrdersKey(riderId), orderIds.stream().map(UUID::toString).toArray());
    }

    /** SMEMBERS of the rider's active set. A malformed member is skipped. */
    public List<UUID> activeOrders(UUID riderId) {
        Set<String> members = redis.opsForSet().members(activeOrdersKey(riderId));
        if (members == null || members.isEmpty()) {
            return List.of();
        }
        return members.stream().map(TrackingStore::uuidOrNull).filter(id -> id != null).toList();
    }

    /** One pipelined HGETALL per order; orders whose hash is missing or unreadable are left out. */
    public List<Route> routes(Collection<UUID> orderIds) {
        List<UUID> ids = List.copyOf(orderIds);
        List<Object> replies = pipelined(ops -> ids.forEach(id -> ops.opsForHash().entries(trackKey(id))));
        List<Route> routes = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            if (replies.get(i) instanceof Map<?, ?> fields) {
                parseRoute(ids.get(i), fields).ifPresent(routes::add);
            }
        }
        return routes;
    }

    public void publish(Publication publication) {
        redis.convertAndSend(channel(publication.orderId()), publication.message());
    }

    public void publishAll(List<Publication> publications) {
        if (publications.isEmpty()) {
            return;
        }
        pipelined(ops -> publications.forEach(p -> {
            ops.convertAndSend(channel(p.orderId()), p.message());
            if (p.etaSeconds() != null) {
                String key = etaKey(p.orderId());
                ops.opsForList().leftPush(key, p.etaSeconds().toString());
                ops.opsForList().trim(key, 0, ETA_HISTORY_SIZE - 1);
                ops.expire(key, ETA_HISTORY_TTL);
            }
        }));
    }

    /** LRANGE of the order's ETA history, oldest first. Unreadable entries are skipped. */
    public List<Long> etaHistory(UUID orderId) {
        List<String> newestFirst = redis.opsForList().range(etaKey(orderId), 0, ETA_HISTORY_SIZE - 1);
        if (newestFirst == null || newestFirst.isEmpty()) {
            return List.of();
        }
        List<Long> samples = new ArrayList<>(newestFirst.size());
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            parseLong(newestFirst.get(i)).ifPresent(samples::add);
        }
        return List.copyOf(samples);
    }

    private static Optional<Long> parseLong(String text) {
        try {
            return Optional.of(Long.parseLong(text));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** Runs {@code commands} in one pipeline and returns their replies in order. */
    private List<Object> pipelined(Consumer<RedisOperations<String, String>> commands) {
        return redis.executePipelined(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings("unchecked")
            public <K, V> Object execute(RedisOperations<K, V> operations) {
                commands.accept((RedisOperations<String, String>) operations);
                return null;
            }
        });
    }

    private static Map<String, String> trackFields(TrackedOrder order) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(RIDER_ID, order.riderId().toString());
        fields.put(STATUS, order.status().name());
        fields.put(RESTAURANT_LAT, Double.toString(order.restaurant().lat()));
        fields.put(RESTAURANT_LNG, Double.toString(order.restaurant().lng()));
        if (order.delivery() != null) {
            fields.put(DELIVERY_LAT, Double.toString(order.delivery().lat()));
            fields.put(DELIVERY_LNG, Double.toString(order.delivery().lng()));
        }
        return Map.copyOf(fields);
    }

    private static Optional<Route> parseRoute(UUID orderId, Map<?, ?> fields) {
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        try {
            GeoPoint restaurant = point(fields, RESTAURANT_LAT, RESTAURANT_LNG);
            if (restaurant == null) {
                return Optional.empty();
            }
            return Optional.of(new Route(orderId, UUID.fromString(text(fields, RIDER_ID)),
                    OrderStatus.valueOf(text(fields, STATUS)), restaurant, point(fields, DELIVERY_LAT, DELIVERY_LNG)));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }

    private static GeoPoint point(Map<?, ?> fields, String lat, String lng) {
        String latText = text(fields, lat);
        String lngText = text(fields, lng);
        if (latText == null || lngText == null) {
            return null;
        }
        return new GeoPoint(Double.parseDouble(latText), Double.parseDouble(lngText));
    }

    private static String text(Map<?, ?> fields, String name) {
        Object value = fields.get(name);
        return value == null ? null : value.toString();
    }

    private static UUID uuidOrNull(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
