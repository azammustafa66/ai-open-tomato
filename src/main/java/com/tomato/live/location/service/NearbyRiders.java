package com.tomato.live.location.service;

import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.config.LocationProperties;
import com.tomato.live.location.dto.NearbyRider;
import com.tomato.live.location.repository.RiderLocationStore;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/**
 * Online riders near a point, nearest first: the query Phase 6 dispatch uses. GEOSEARCH finds candidates, then
 * last_seen filters out riders silent for the offline window, even if the sweeper has not removed them yet.
 * When stale riders take up the COUNT, the search is repeated with COUNT doubled until {@code count} online
 * riders are found or there are no more riders inside the radius.
 */
@Service
@NamedInterface("api")
public class NearbyRiders {

    private final RiderLocationStore store;
    private final OfflinePolicy policy;
    private final Clock clock;

    @Autowired
    public NearbyRiders(RiderLocationStore store, LocationProperties properties, Clock clock) {
        this.store = store;
        this.policy = new OfflinePolicy(properties);
        this.clock = clock;
    }

    public List<NearbyRider> within(GeoPoint center, double radiusMeters, int count) {
        requireValid(center, radiusMeters, count);
        Instant now = clock.instant();
        int fetch = count;
        while (true) {
            List<RiderLocationStore.GeoHit> hits = store.nearest(center, radiusMeters, fetch);
            List<NearbyRider> online = online(hits, now);
            boolean exhausted = hits.size() < fetch || fetch == Integer.MAX_VALUE;
            if (online.size() >= count || exhausted) {
                return online.size() > count ? List.copyOf(online.subList(0, count)) : online;
            }
            fetch = (int) Math.min(2L * fetch, Integer.MAX_VALUE);
        }
    }

    private List<NearbyRider> online(List<RiderLocationStore.GeoHit> hits, Instant now) {
        List<Double> lastSeen = store.lastSeenMillis(hits.stream().map(RiderLocationStore.GeoHit::riderId).toList());
        List<NearbyRider> online = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            Double seen = i < lastSeen.size() ? lastSeen.get(i) : null;
            if (seen != null && policy.isOnline(seen, now)) {
                RiderLocationStore.GeoHit hit = hits.get(i);
                online.add(new NearbyRider(hit.riderId(), hit.distanceMeters()));
            }
        }
        return List.copyOf(online);
    }

    private static void requireValid(GeoPoint center, double radiusMeters, int count) {
        if (center == null) {
            throw new IllegalArgumentException("center is required");
        }
        if (!Double.isFinite(radiusMeters) || radiusMeters <= 0) {
            throw new IllegalArgumentException("radiusMeters must be a positive number, got " + radiusMeters);
        }
        if (count <= 0) {
            throw new IllegalArgumentException("count must be > 0, got " + count);
        }
    }
}
