package com.tomato.live.location.service;

import com.tomato.live.location.config.LocationProperties;
import java.time.Instant;

/**
 * The one offline rule, shared by {@link OfflineSweeper} and {@link NearbyRiders}: a rider whose last ping is
 * {@code offlineSeconds} old or older is offline. Exactly at the threshold counts as offline.
 */
final class OfflinePolicy {

    private final long offlineMillis;

    OfflinePolicy(LocationProperties properties) {
        this.offlineMillis = properties.offline().toMillis();
    }

    /** Last-seen scores at or below this are offline. */
    long cutoffMillis(Instant now) {
        return now.toEpochMilli() - offlineMillis;
    }

    boolean isOnline(double lastSeenMillis, Instant now) {
        return lastSeenMillis > cutoffMillis(now);
    }
}
