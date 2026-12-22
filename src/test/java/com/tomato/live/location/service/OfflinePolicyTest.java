package com.tomato.live.location.service;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.location.config.LocationProperties;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class OfflinePolicyTest {

    private static final Instant NOW = Instant.parse("2030-06-01T12:00:00Z");
    private final OfflinePolicy policy = new OfflinePolicy(new LocationProperties(60));

    @Test
    void cutoffIsNowMinusTheOfflineWindow() {
        assertThat(policy.cutoffMillis(NOW)).isEqualTo(NOW.toEpochMilli() - 60_000);
    }

    @Test
    void aRiderSeenJustUnder60sAgoIsOnline() {
        assertThat(policy.isOnline(NOW.toEpochMilli() - 59_999, NOW)).isTrue();
    }

    @Test
    void aRiderSilentForExactly60sIsOffline() {
        assertThat(policy.isOnline(NOW.toEpochMilli() - 60_000, NOW)).isFalse();
    }

    @Test
    void aRiderSilentForMoreThan60sIsOffline() {
        assertThat(policy.isOnline(NOW.toEpochMilli() - 61_000, NOW)).isFalse();
    }

    @Test
    void aRiderSeenNowIsOnline() {
        assertThat(policy.isOnline(NOW.toEpochMilli(), NOW)).isTrue();
    }

    @Test
    void theWindowFollowsConfiguration() {
        OfflinePolicy thirty = new OfflinePolicy(new LocationProperties(30));
        assertThat(thirty.isOnline(NOW.toEpochMilli() - 29_999, NOW)).isTrue();
        assertThat(thirty.isOnline(NOW.toEpochMilli() - 30_000, NOW)).isFalse();
    }
}
