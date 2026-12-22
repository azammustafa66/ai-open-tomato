package com.tomato.live.location;

import com.tomato.live.common.GeoPoint;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/** Records a ping in Redis only, then announces it. No database access on this path. */
@Service
class RiderLocationService {

    private final RiderLocationStore store;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    RiderLocationService(RiderLocationStore store, ApplicationEventPublisher events, Clock clock) {
        this.store = store;
        this.events = events;
        this.clock = clock;
    }

    void ping(UUID riderId, GeoPoint point) {
        Instant at = Instant.ofEpochMilli(clock.millis());
        store.record(new RiderPosition(riderId, point), at);
        events.publishEvent(new RiderLocationUpdated(riderId, point, at));
    }
}
