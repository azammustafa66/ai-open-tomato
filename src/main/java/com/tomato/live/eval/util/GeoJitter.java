package com.tomato.live.eval.util;

import com.tomato.live.common.model.GeoPoint;
import java.util.random.RandomGenerator;

/** Random points spread uniformly over a disk around a centre. */
public final class GeoJitter {

    private static final double FULL_CIRCLE_DEGREES = 360;

    private GeoJitter() {}

    public static GeoPoint around(GeoPoint center, double maxMeters, RandomGenerator random) {
        // sqrt makes the density uniform per unit area instead of bunching points near the centre.
        double distance = maxMeters * Math.sqrt(random.nextDouble());
        double bearing = FULL_CIRCLE_DEGREES * random.nextDouble();
        return center.destination(bearing, distance);
    }
}
