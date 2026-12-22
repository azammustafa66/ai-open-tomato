package com.tomato.live.location;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.config.LocationProperties;
import com.tomato.live.location.dto.RiderPosition;
import com.tomato.live.location.repository.RiderLocationStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Shared setup for the location ITs. They run against the one Testcontainers Redis, so each test picks its own
 * random centre (far from every other test's riders) and works at a far-future time: the app's real scheduled
 * sweeper, running on the system clock, never sees that data as stale.
 */
final class LocationFixtures {

    static final Instant FUTURE = Instant.parse("2100-01-01T00:00:00Z");
    static final LocationProperties DEFAULT_PROPERTIES = new LocationProperties(60);

    private LocationFixtures() {}

    static Clock clockAt(Instant now) {
        return Clock.fixed(now, ZoneOffset.UTC);
    }

    /** A centre away from the poles and the antimeridian, so a few km around it never wraps. */
    static GeoPoint randomCenter() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return new GeoPoint(random.nextDouble(-60, 60), random.nextDouble(-170, 170));
    }

    /** A new rider placed {@code meters} north of {@code center}, last seen {@code silentFor} before {@code now}. */
    static UUID placeRider(RiderLocationStore store, GeoPoint center, double meters, Instant now, Duration silentFor) {
        UUID riderId = UUID.randomUUID();
        store.recordAll(List.of(new RiderPosition(riderId, center.destination(0, meters))),
                now.minus(silentFor));
        return riderId;
    }
}
