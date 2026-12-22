package com.tomato.live.location;

import java.time.Clock;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every 5 s, removes riders silent for the offline window from both Redis keys. Read and remove are two steps:
 * a rider who pings in between is removed while fresh, and is back with their next ping (accepted race).
 */
@Component
class OfflineSweeper {

    static final long SWEEP_INTERVAL_MS = 5_000;

    private static final Logger log = LoggerFactory.getLogger(OfflineSweeper.class);

    private final RiderLocationStore store;
    private final OfflinePolicy policy;
    private final Clock clock;

    @Autowired
    OfflineSweeper(RiderLocationStore store, LocationProperties properties, Clock clock) {
        this.store = store;
        this.policy = new OfflinePolicy(properties);
        this.clock = clock;
    }

    @Scheduled(fixedDelay = SWEEP_INTERVAL_MS, initialDelay = SWEEP_INTERVAL_MS)
    void scheduledSweep() {
        try {
            sweep();
        } catch (RuntimeException e) {
            log.warn("Offline sweep failed; retrying in {} ms", SWEEP_INTERVAL_MS, e);
        }
    }

    /** Returns how many riders were taken offline. */
    int sweep() {
        Set<String> stale = store.seenAtOrBefore(policy.cutoffMillis(clock.instant()));
        store.remove(stale);
        if (!stale.isEmpty()) {
            log.debug("Took {} silent riders offline", stale.size());
        }
        return stale.size();
    }
}
