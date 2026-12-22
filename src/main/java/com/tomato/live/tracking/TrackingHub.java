package com.tomato.live.tracking;

import com.tomato.live.order.OrderStatus;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * This instance's open streams, by order. The first local subscriber of an order SUBSCRIBEs its channel
 * {@code order:{id}} and the last one to leave UNSUBSCRIBEs it. Every message on a subscribed channel, whoever
 * published it, is queued to this instance's subscribers of that order and nowhere else.
 */
@Component
class TrackingHub implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(TrackingHub.class);
    private static final String CHANNEL_PREFIX = "order:";

    private final RedisMessageListenerContainer container;
    private final ObjectMapper json;
    private final Map<UUID, Set<Subscriber>> subscribers = new ConcurrentHashMap<>();
    /** Channels this instance holds a SUBSCRIBE on; changed only under {@link #subscriptions}. */
    private final Set<UUID> subscribed = ConcurrentHashMap.newKeySet();
    private final ReentrantLock subscriptions = new ReentrantLock();

    TrackingHub(RedisMessageListenerContainer container, ObjectMapper json) {
        this.container = container;
        this.json = json;
    }

    /**
     * Registers the subscriber and returns once the order's channel is subscribed, so nothing published after
     * this call is missed. Never call it from the Redis listener thread (the SUBSCRIBE wait would deadlock).
     * If the SUBSCRIBE fails the subscriber is unregistered and the error rethrown; the next stream retries it.
     */
    void add(UUID orderId, Subscriber subscriber) {
        subscribers.compute(orderId, (id, set) -> {
            Set<Subscriber> current = set == null ? ConcurrentHashMap.newKeySet() : set;
            current.add(subscriber);
            return current;
        });
        try {
            subscribe(orderId);
        } catch (RuntimeException e) {
            remove(orderId, subscriber);
            throw e;
        }
    }

    private void subscribe(UUID orderId) {
        subscriptions.lock();
        try {
            if (!subscribed.contains(orderId)) {
                container.addMessageListener(this, new ChannelTopic(TrackingStore.channel(orderId)));
                subscribed.add(orderId);
            }
        } finally {
            subscriptions.unlock();
        }
    }

    /** Non-blocking (safe on any thread): the UNSUBSCRIBE, when this was the last subscriber, runs elsewhere. */
    void remove(UUID orderId, Subscriber subscriber) {
        subscribers.computeIfPresent(orderId, (id, set) -> {
            set.remove(subscriber);
            return set.isEmpty() ? null : set;
        });
        if (!subscribers.containsKey(orderId)) {
            Thread.ofVirtual().name("sse-unsubscribe").start(() -> unsubscribeIfIdle(orderId));
        }
    }

    /** Queues a heartbeat comment to every open stream on this instance. */
    void heartbeat() {
        subscribers.values().forEach(set -> set.forEach(subscriber -> subscriber.offer(Frame.HEARTBEAT)));
    }

    int subscriberCount(UUID orderId) {
        Set<Subscriber> set = subscribers.get(orderId);
        return set == null ? 0 : set.size();
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        try {
            UUID orderId = UUID.fromString(channel.substring(CHANNEL_PREFIX.length()));
            Set<Subscriber> set = subscribers.get(orderId);
            if (set == null || set.isEmpty()) {
                return;
            }
            Frame frame = toFrame(json.readTree(message.getBody()));
            set.forEach(subscriber -> subscriber.offer(frame));
        } catch (IllegalArgumentException | IndexOutOfBoundsException | JacksonException e) {
            log.warn("Dropping malformed tracking message on {}: {}", channel, e.getMessage());
        }
    }

    private Frame toFrame(JsonNode envelope) {
        JsonNode event = envelope.get("event");
        JsonNode data = envelope.get("data");
        if (event == null || !event.isString() || data == null || !data.isObject()) {
            throw new IllegalArgumentException("expected {\"event\": string, \"data\": object}");
        }
        String name = event.asString();
        return Frame.event(name, json.writeValueAsString(data), endsStream(name, data));
    }

    private static boolean endsStream(String event, JsonNode data) {
        if (!TrackingEvents.STATUS.equals(event)) {
            return false;
        }
        JsonNode status = data.get("status");
        return status != null && (OrderStatus.DELIVERED.name().equals(status.asString())
                || OrderStatus.CANCELLED.name().equals(status.asString()));
    }

    private void unsubscribeIfIdle(UUID orderId) {
        subscriptions.lock();
        try {
            if (!subscribers.containsKey(orderId) && subscribed.remove(orderId)) {
                container.removeMessageListener(this, new ChannelTopic(TrackingStore.channel(orderId)));
            }
        } catch (RuntimeException e) {
            log.warn("UNSUBSCRIBE {} failed", TrackingStore.channel(orderId), e);
        } finally {
            subscriptions.unlock();
        }
    }
}
