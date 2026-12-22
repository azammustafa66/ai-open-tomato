package com.tomato.live.location;

import static com.tomato.live.location.LocationFixtures.DEFAULT_PROPERTIES;
import static com.tomato.live.location.LocationFixtures.FUTURE;
import static com.tomato.live.location.LocationFixtures.clockAt;
import static com.tomato.live.location.LocationFixtures.placeRider;
import static com.tomato.live.location.LocationFixtures.randomCenter;
import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.config.LocationProperties;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.location.service.OfflineSweeper;
import com.tomato.live.support.IntegrationTest;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

@IntegrationTest
class OfflineSweeperIT {

    @Autowired RiderLocationStore store;
    @Autowired StringRedisTemplate redis;

    private final GeoPoint center = randomCenter();

    private UUID rider(Duration silentFor) {
        return placeRider(store, center, 100, FUTURE, silentFor);
    }

    private boolean inGeo(UUID riderId) {
        return redis.opsForGeo().position(RiderLocationStore.GEO_KEY, riderId.toString()).getFirst() != null;
    }

    private boolean inLastSeen(UUID riderId) {
        return redis.opsForZSet().score(RiderLocationStore.LAST_SEEN_KEY, riderId.toString()) != null;
    }

    private void assertPresent(UUID riderId) {
        assertThat(inGeo(riderId)).as("in riders:geo").isTrue();
        assertThat(inLastSeen(riderId)).as("in riders:last_seen").isTrue();
    }

    private void assertGone(UUID riderId) {
        assertThat(inGeo(riderId)).as("in riders:geo").isFalse();
        assertThat(inLastSeen(riderId)).as("in riders:last_seen").isFalse();
    }

    @Test
    void staleRidersLeaveBothKeysAndFreshOnesStay() {
        UUID stale = rider(Duration.ofSeconds(61));
        UUID longGone = rider(Duration.ofHours(1));
        UUID fresh = rider(Duration.ofSeconds(5));
        UUID now = rider(Duration.ZERO);

        int removed = new OfflineSweeper(store, DEFAULT_PROPERTIES, clockAt(FUTURE)).sweep();

        assertThat(removed).isGreaterThanOrEqualTo(2);
        assertGone(stale);
        assertGone(longGone);
        assertPresent(fresh);
        assertPresent(now);
    }

    @Test
    void exactly60sSilentIsRemovedAndJustUnderStays() {
        UUID exactly60 = rider(Duration.ofSeconds(60));
        UUID justUnder = rider(Duration.ofMillis(59_999));

        new OfflineSweeper(store, DEFAULT_PROPERTIES, clockAt(FUTURE)).sweep();

        assertGone(exactly60);
        assertPresent(justUnder);
    }

    @Test
    void theThresholdFollowsConfiguration() {
        UUID silent31 = rider(Duration.ofSeconds(31));
        UUID silent29 = rider(Duration.ofSeconds(29));

        new OfflineSweeper(store, new LocationProperties(30), clockAt(FUTURE)).sweep();

        assertGone(silent31);
        assertPresent(silent29);
    }

    @Test
    void sweepingWithNothingStaleRemovesNothingOfOurs() {
        UUID fresh = rider(Duration.ZERO);

        new OfflineSweeper(store, DEFAULT_PROPERTIES, clockAt(FUTURE.minusSeconds(3_600))).sweep();

        assertPresent(fresh);
    }
}
