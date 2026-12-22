package com.tomato.live.location;

import static com.tomato.live.location.LocationFixtures.DEFAULT_PROPERTIES;
import static com.tomato.live.location.LocationFixtures.clockAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.jayway.jsonpath.JsonPath;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.NearbyRider;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.location.service.NearbyRiders;
import com.tomato.live.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Riders seeded by the SPEC hook are dispatchable at once, and drop out once they have been silent for 60 s. */
@IntegrationTest
class EvalRidersNearbyIT {

    private static final double SEARCH_RADIUS_METERS = 3_000;

    @Autowired MockMvc mvc;
    @Autowired NearbyRiders nearby;
    @Autowired RiderLocationStore store;
    @Autowired Clock clock;

    private final GeoPoint near = LocationFixtures.randomCenter();

    private List<UUID> seedRiders(int count) throws Exception {
        String body = String.format(Locale.ROOT, """
                {"riders": %d, "near": {"lat": %s, "lng": %s}}""", count, near.lat(), near.lng());
        String json = mvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.<List<String>>read(json, "$.riders[*].id").stream().map(UUID::fromString).toList();
    }

    private static List<UUID> ids(List<NearbyRider> riders) {
        return riders.stream().map(NearbyRider::riderId).toList();
    }

    @Test
    void seededRidersAreReturnedByNearbyRiders() throws Exception {
        List<UUID> seeded = seedRiders(5);

        List<NearbyRider> found = nearby.within(near, SEARCH_RADIUS_METERS, 10);

        assertThat(ids(found)).containsExactlyInAnyOrderElementsOf(seeded);
        assertThat(found).isSortedAccordingTo((a, b) -> Double.compare(a.distanceMeters(), b.distanceMeters()));
    }

    @Test
    void seededRidersDropOutOnceSilentFor60s() throws Exception {
        seedRiders(3);
        Clock oneMinuteLater = clockAt(clock.instant().plusSeconds(60));
        Clock justBefore = clockAt(clock.instant().plusSeconds(55));

        assertThat(new NearbyRiders(store, DEFAULT_PROPERTIES, justBefore).within(near, SEARCH_RADIUS_METERS, 10))
                .hasSize(3);
        assertThat(new NearbyRiders(store, DEFAULT_PROPERTIES, oneMinuteLater).within(near, SEARCH_RADIUS_METERS, 10))
                .isEmpty();
    }
}
