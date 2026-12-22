package com.tomato.live.tracking.service;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.tracking.config.TrackingProperties;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EtaCalculatorTest {

    private static final double METERS_PER_SECOND_AT_20_KMH = 20_000.0 / 3_600.0;
    private static final long BUFFER = 60;
    private static final long NO_RIDER_WAIT = 600;

    private final EtaCalculator eta = new EtaCalculator(properties(20));
    private final GeoPoint restaurant = new GeoPoint(12.9, 77.6);
    private final GeoPoint customer = restaurant.destination(0, 2_000);
    private final UUID rider = UUID.randomUUID();

    private static TrackingProperties properties(double kmh) {
        return new TrackingProperties(kmh, Duration.ofSeconds(15), Duration.ofMinutes(30));
    }

    private static long seconds(double meters) {
        return (long) Math.ceil(meters / METERS_PER_SECOND_AT_20_KMH);
    }

    @Test
    void beforePickupIsRiderToRestaurantPlusRestaurantToCustomerPlusBuffer() {
        GeoPoint riderAt = restaurant.destination(180, 1_000);
        double meters = riderAt.distanceMeters(restaurant) + restaurant.distanceMeters(customer);

        assertThat(eta.etaSeconds(OrderStatus.READY, rider, riderAt, restaurant, customer))
                .hasValue((long) Math.ceil(meters / METERS_PER_SECOND_AT_20_KMH + BUFFER));
    }

    @Test
    void afterPickupIsRiderToCustomerPlusBuffer() {
        GeoPoint riderAt = restaurant.destination(0, 1_000);
        double meters = riderAt.distanceMeters(customer);

        assertThat(eta.etaSeconds(OrderStatus.PICKED_UP, rider, riderAt, restaurant, customer))
                .hasValue((long) Math.ceil(meters / METERS_PER_SECOND_AT_20_KMH + BUFFER));
    }

    @Test
    void aRiderAtTheCustomerAfterPickupIsJustTheBuffer() {
        assertThat(eta.etaSeconds(OrderStatus.PICKED_UP, rider, customer, restaurant, customer)).hasValue(BUFFER);
    }

    @Test
    void partialSecondsRoundUp() {
        GeoPoint riderAt = customer.destination(90, 1);
        assertThat(eta.etaSeconds(OrderStatus.PICKED_UP, rider, riderAt, restaurant, customer)).hasValue(BUFFER + 1);
    }

    @Test
    void theSpeedIsConfigurable() {
        EtaCalculator faster = new EtaCalculator(properties(40));
        GeoPoint riderAt = restaurant;

        long at20 = eta.etaSeconds(OrderStatus.PICKED_UP, rider, riderAt, restaurant, customer).getAsLong();
        long at40 = faster.etaSeconds(OrderStatus.PICKED_UP, rider, riderAt, restaurant, customer).getAsLong();

        assertThat(at20 - BUFFER).isCloseTo(2 * (at40 - BUFFER), org.assertj.core.data.Offset.offset(1L));
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PLACED", "ACCEPTED", "READY"})
    void withNoRiderYetItIsTenMinutesPlusRestaurantToCustomerPlusBuffer(OrderStatus status) {
        double meters = restaurant.distanceMeters(customer);

        assertThat(eta.etaSeconds(status, null, null, restaurant, customer))
                .hasValue((long) Math.ceil(NO_RIDER_WAIT + meters / METERS_PER_SECOND_AT_20_KMH + BUFFER));
        assertThat(seconds(meters)).isPositive();
    }

    @Test
    void aPickupOrderWithNoDeliveryPointHasNoEta() {
        assertThat(eta.etaSeconds(OrderStatus.READY, null, null, restaurant, null)).isEmpty();
        assertThat(eta.etaSeconds(OrderStatus.READY, rider, restaurant, restaurant, null)).isEmpty();
        assertThat(eta.etaSeconds(OrderStatus.PICKED_UP, rider, restaurant, restaurant, null)).isEmpty();
    }

    @Test
    void anAssignedRiderWithNoKnownPositionHasNoEta() {
        assertThat(eta.etaSeconds(OrderStatus.READY, rider, null, restaurant, customer)).isEmpty();
        assertThat(eta.etaSeconds(OrderStatus.PICKED_UP, rider, null, restaurant, customer)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"DELIVERED", "CANCELLED"})
    void aFinishedOrderHasNoEta(OrderStatus status) {
        assertThat(eta.etaSeconds(status, rider, restaurant, restaurant, customer)).isEmpty();
        assertThat(eta.etaSeconds(status, null, null, restaurant, customer)).isEmpty();
    }
}
