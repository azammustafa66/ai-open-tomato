package com.tomato.live.tracking.service;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.auth.model.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.order.service.OrderTracking;
import com.tomato.live.tracking.config.TrackingProperties;
import com.tomato.live.tracking.stream.Frame;
import com.tomato.live.tracking.stream.Subscriber;
import com.tomato.live.tracking.stream.TrackingEvents.Position;
import com.tomato.live.tracking.stream.TrackingEvents.SnapshotEvent;
import com.tomato.live.tracking.stream.TrackingEvents;
import com.tomato.live.tracking.stream.TrackingHub;
import java.time.Clock;
import java.util.OptionalLong;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/** Opens a tracking stream: access check, subscribe, then the snapshot as the stream's first frame. */
@Service
@RequiredArgsConstructor
public class TrackingService {

    /** Frames a stream may have waiting before its client counts as too slow and is dropped. */
    static final int QUEUE_CAPACITY = 32;

    private final OrderTracking orders;
    private final OrderEta eta;
    private final TrackingHub hub;
    private final TrackingProperties properties;
    private final ObjectMapper json;
    private final Clock clock;

    /** 404 ORDER_NOT_FOUND unless the order exists and the caller is its customer or an admin. */
    public SseEmitter open(CurrentActor actor, UUID orderId) {
        orders.find(orderId).filter(order -> canTrack(actor, order)).orElseThrow(TrackingService::notFound);

        SseEmitter emitter = new SseEmitter(properties.emitterTimeout().toMillis());
        Subscriber[] holder = new Subscriber[1];
        Subscriber subscriber = new Subscriber(emitter, QUEUE_CAPACITY, () -> hub.remove(orderId, holder[0]));
        holder[0] = subscriber;
        emitter.onCompletion(subscriber::close);
        emitter.onTimeout(subscriber::close);
        emitter.onError(error -> subscriber.close());

        try {
            hub.add(orderId, subscriber);
            TrackedOrder current = orders.find(orderId).orElseThrow(TrackingService::notFound);
            subscriber.start(snapshotFrame(current));
        } catch (RuntimeException e) {
            subscriber.close();
            throw e;
        }
        return emitter;
    }

    private static boolean canTrack(CurrentActor actor, TrackedOrder order) {
        return actor.role() == Role.ADMIN
                || (actor.role() == Role.CUSTOMER && actor.actorId().equals(order.customerId()));
    }

    private Frame snapshotFrame(TrackedOrder order) {
        GeoPoint riderAt = eta.riderAt(order);
        OptionalLong seconds = eta.estimate(order, riderAt);
        SnapshotEvent snapshot = new SnapshotEvent(order.id(), order.status(), order.riderId(),
                Position.of(riderAt), seconds.isPresent() ? seconds.getAsLong() : null, clock.instant());
        return Frame.event(TrackingEvents.SNAPSHOT, json.writeValueAsString(snapshot),
                EtaCalculator.isFinished(order.status()));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "No such order");
    }
}
