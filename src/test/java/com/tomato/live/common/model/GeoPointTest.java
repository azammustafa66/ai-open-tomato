package com.tomato.live.common.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;


import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class GeoPointTest {

    @Test
    void distanceToSelfIsZero() {
        GeoPoint p = new GeoPoint(12.9716, 77.5946);

        assertThat(p.distanceMeters(p)).isZero();
    }

    @Test
    void oneDegreeOfLongitudeAtEquatorIsAbout111Km() {
        double d = new GeoPoint(0, 0).distanceMeters(new GeoPoint(0, 1));

        assertThat(d).isCloseTo(111_195, within(5.0));
    }

    @ParameterizedTest
    @CsvSource({"0, 1000", "90, 1000", "180, 250", "270, 2000", "45, 5000"})
    void destinationLandsAtTheRequestedDistance(double bearing, double meters) {
        GeoPoint start = new GeoPoint(12.9716, 77.5946);

        GeoPoint end = start.destination(bearing, meters);

        assertThat(end.distanceMeters(start)).isCloseTo(meters, within(0.5));
    }

    @Test
    void destinationAcrossTheAntimeridianStaysInRange() {
        GeoPoint end = new GeoPoint(0, 179.999).destination(90, 1000);

        assertThat(end.lng()).isBetween(-180.0, 180.0);
        assertThat(end.lng()).isNegative();
    }

    @ParameterizedTest
    @CsvSource({"90.1, 0", "-90.1, 0", "0, 180.1", "0, -180.1", "NaN, 0", "0, NaN"})
    void rejectsOutOfRangeCoordinates(double lat, double lng) {
        assertThatThrownBy(() -> new GeoPoint(lat, lng)).isInstanceOf(IllegalArgumentException.class);
    }
}
