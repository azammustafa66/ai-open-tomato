package com.tomato.live.location.service;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.RiderPosition;
import com.tomato.live.location.event.RiderLocationUpdated;
import com.tomato.live.location.repository.RiderLocationStore;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/** Records a ping in Redis only, then announces it. No database access on this path. */
@Service
@RequiredArgsConstructor
public class RiderLocationService {

    private final RiderLocationStore store;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public void ping(UUID riderId, GeoPoint point) {
        Instant at = Instant.ofEpochMilli(clock.millis());
        store.record(new RiderPosition(riderId, point), at);
        events.publishEvent(new RiderLocationUpdated(riderId, point, at));
    }
}
