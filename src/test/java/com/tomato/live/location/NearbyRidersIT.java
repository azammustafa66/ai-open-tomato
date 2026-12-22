package com.tomato.live.location;

import static com.tomato.live.location.LocationFixtures.DEFAULT_PROPERTIES;
import static com.tomato.live.location.LocationFixtures.FUTURE;
import static com.tomato.live.location.LocationFixtures.clockAt;
import static com.tomato.live.location.LocationFixtures.placeRider;
import static com.tomato.live.location.LocationFixtures.randomCenter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;


import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.NearbyRider;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.location.service.NearbyRiders;
import com.tomato.live.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

@IntegrationTest
class NearbyRidersIT {

    private static final Duration FRESH = Duration.ZERO;
    private static final Duration LONG_GONE = Duration.ofMinutes(5);
    private static final double GEO_PRECISION_METERS = 2;

    @Autowired RiderLocationStore store;
    @Autowired StringRedisTemplate redis;

    private final GeoPoint center = randomCenter();
    private NearbyRiders nearby;

    @BeforeEach
    void setUp() {
        nearby = new NearbyRiders(store, DEFAULT_PROPERTIES, clockAt(FUTURE));
    }

    private UUID rider(double meters, Duration silentFor) {
        return placeRider(store, center, meters, FUTURE, silentFor);
    }

    private static List<UUID> ids(List<NearbyRider> riders) {
        return riders.stream().map(NearbyRider::riderId).toList();
    }

    @Test
    void ridersComeBackNearestFirstWithTheirDistance() {
        UUID far = rider(600, FRESH);
        UUID near = rider(100, FRESH);
        UUID middle = rider(300, FRESH);

        List<NearbyRider> found = nearby.within(center, 1_000, 10);

        assertThat(ids(found)).containsExactly(near, middle, far);
        assertThat(found.get(0).distanceMeters()).isCloseTo(100, within(GEO_PRECISION_METERS));
        assertThat(found.get(1).distanceMeters()).isCloseTo(300, within(GEO_PRECISION_METERS));
        assertThat(found.get(2).distanceMeters()).isCloseTo(600, within(GEO_PRECISION_METERS));
    }

    @Test
    void ridersOutsideTheRadiusAreLeftOut() {
        UUID inside = rider(900, FRESH);
        rider(1_100, FRESH);

        assertThat(ids(nearby.within(center, 1_000, 10))).containsExactly(inside);
    }

    @Test
    void countCapsTheResultToTheNearest() {
        UUID first = rider(100, FRESH);
        UUID second = rider(200, FRESH);
        rider(300, FRESH);
        rider(400, FRESH);

        assertThat(ids(nearby.within(center, 1_000, 2))).containsExactly(first, second);
    }

    @Test
    void ridersSilentFor60sOrMoreAreExcludedEvenBeforeTheSweeperRemovesThem() {
        UUID silent61 = rider(100, Duration.ofSeconds(61));
        UUID silent60 = rider(200, Duration.ofSeconds(60));
        UUID justFresh = rider(300, Duration.ofMillis(59_999));

        assertThat(ids(nearby.within(center, 1_000, 10))).containsExactly(justFresh);
        assertThat(store.lastSeenMillis(List.of(silent61, silent60))).doesNotContainNull();
    }

    @Test
    void staleRidersNearestTheCentreDoNotCrowdOutFreshOnes() {
        rider(50, LONG_GONE);
        rider(60, LONG_GONE);
        rider(70, LONG_GONE);
        UUID fresh1 = rider(100, FRESH);
        UUID fresh2 = rider(110, FRESH);
        rider(120, FRESH);

        assertThat(ids(nearby.within(center, 1_000, 2))).containsExactly(fresh1, fresh2);
    }

    @Test
    void fewerFreshRidersThanCountReturnsAllOfThem() {
        rider(50, LONG_GONE);
        rider(60, LONG_GONE);
        rider(70, LONG_GONE);
        UUID onlyFresh = rider(100, FRESH);

        assertThat(ids(nearby.within(center, 1_000, 3))).containsExactly(onlyFresh);
    }

    @Test
    void aRiderInGeoButMissingFromLastSeenCountsAsOffline() {
        UUID ghost = rider(100, FRESH);
        UUID fresh = rider(200, FRESH);
        redis.opsForZSet().remove(RiderLocationStore.LAST_SEEN_KEY, ghost.toString());

        assertThat(ids(nearby.within(center, 1_000, 10))).containsExactly(fresh);
    }

    @Test
    void anEmptyAreaReturnsNothing() {
        assertThat(nearby.within(center, 1_000, 5)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"0, 5", "-1, 5", "1000, 0", "1000, -3", "NaN, 5", "Infinity, 5"})
    void badArgumentsAreRejected(double radiusMeters, int count) {
        assertThatThrownBy(() -> nearby.within(center, radiusMeters, count))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNullCenterIsRejected() {
        assertThatThrownBy(() -> nearby.within(null, 1_000, 5)).isInstanceOf(IllegalArgumentException.class);
    }
}
