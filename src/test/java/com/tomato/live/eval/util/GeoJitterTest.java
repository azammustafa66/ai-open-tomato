package com.tomato.live.eval.util;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.common.model.GeoPoint;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class GeoJitterTest {

    private static final GeoPoint CENTER = new GeoPoint(12.9716, 77.5946);
    private static final double RADIUS_METERS = 2_000;
    private static final int SAMPLES = 5_000;

    private static List<Double> sampleDistances() {
        SplittableRandom random = new SplittableRandom(42);
        return IntStream.range(0, SAMPLES)
                .mapToObj(i -> GeoJitter.around(CENTER, RADIUS_METERS, random).distanceMeters(CENTER))
                .toList();
    }

    @Test
    void everyPointIsWithinTheRadius() {
        assertThat(sampleDistances()).allSatisfy(d -> assertThat(d).isLessThanOrEqualTo(RADIUS_METERS + 0.5));
    }

    @Test
    void pointsAreSpreadUniformlyOverTheDiskNotBunchedAtTheCentre() {
        List<Double> distances = sampleDistances();
        double mean = distances.stream().mapToDouble(Double::doubleValue).average().orElseThrow();

        // Uniform over a disk of radius R: mean distance from centre is 2R/3.
        assertThat(mean).isCloseTo(RADIUS_METERS * 2 / 3, org.assertj.core.api.Assertions.within(50.0));
        assertThat(distances).anySatisfy(d -> assertThat(d).isGreaterThan(RADIUS_METERS * 0.95));
    }

    @Test
    void zeroRadiusReturnsTheCentre() {
        GeoPoint p = GeoJitter.around(CENTER, 0, new SplittableRandom(1));

        assertThat(p.distanceMeters(CENTER)).isLessThan(0.001);
    }
}
