package com.tomato.live.common.model;

/**
 * A WGS84 position in degrees. Distances use the haversine formula on a spherical Earth, which is
 * accurate to well under 1% at city scale: good enough for the dispatch radius and ETA.
 */
public record GeoPoint(double lat, double lng) {

    public static final double EARTH_RADIUS_METERS = 6_371_000;
    private static final double MAX_LAT = 90;
    private static final double MAX_LNG = 180;

    public GeoPoint {
        if (!(Math.abs(lat) <= MAX_LAT)) {
            throw new IllegalArgumentException("lat must be in [-90, 90]: " + lat);
        }
        if (!(Math.abs(lng) <= MAX_LNG)) {
            throw new IllegalArgumentException("lng must be in [-180, 180]: " + lng);
        }
    }

    /** Great-circle distance in meters. */
    public double distanceMeters(GeoPoint other) {
        double phi1 = Math.toRadians(lat);
        double phi2 = Math.toRadians(other.lat);
        double dPhi = phi2 - phi1;
        double dLambda = Math.toRadians(other.lng - lng);
        double h = Math.pow(Math.sin(dPhi / 2), 2)
                + Math.cos(phi1) * Math.cos(phi2) * Math.pow(Math.sin(dLambda / 2), 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    /** The point reached by travelling {@code meters} from here along {@code bearingDegrees} (0 = north). */
    public GeoPoint destination(double bearingDegrees, double meters) {
        double delta = meters / EARTH_RADIUS_METERS;
        double theta = Math.toRadians(bearingDegrees);
        double phi1 = Math.toRadians(lat);
        double lambda1 = Math.toRadians(lng);
        double phi2 = Math.asin(Math.sin(phi1) * Math.cos(delta)
                + Math.cos(phi1) * Math.sin(delta) * Math.cos(theta));
        double lambda2 = lambda1 + Math.atan2(
                Math.sin(theta) * Math.sin(delta) * Math.cos(phi1),
                Math.cos(delta) - Math.sin(phi1) * Math.sin(phi2));
        return new GeoPoint(Math.toDegrees(phi2), normalizeLng(Math.toDegrees(lambda2)));
    }

    private static double normalizeLng(double lng) {
        double wrapped = ((lng + MAX_LNG) % 360 + 360) % 360 - MAX_LNG;
        return wrapped == -MAX_LNG ? MAX_LNG : wrapped;
    }
}
