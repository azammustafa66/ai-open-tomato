package com.tomato.live.location;

import static com.tomato.live.location.LocationFixtures.DEFAULT_PROPERTIES;
import static com.tomato.live.location.LocationFixtures.clockAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.jayway.jsonpath.JsonPath;
import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.location.dto.NearbyRider;
import com.tomato.live.location.event.RiderLocationUpdated;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.location.service.NearbyRiders;
import com.tomato.live.location.service.OfflineSweeper;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
@RecordApplicationEvents
class RiderLocationPingIT {

    private static final double COORDINATE_PRECISION = 1e-5;

    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired RedisConnectionFactory connectionFactory;
    @Autowired RiderLocationStore store;
    @Autowired NearbyRiders nearby;
    @Autowired Clock clock;
    @Autowired ApplicationEvents events;
    @Autowired JdbcClient jdbc;
    @Autowired UserAccounts users;
    @Autowired RestaurantDirectory restaurants;
    @Autowired RiderRegistry riders;
    @Autowired JwtService jwt;

    private OrderWorld world;
    private final GeoPoint here = LocationFixtures.randomCenter();

    @BeforeEach
    void setUp() {
        world = new OrderWorld(jdbc, users, restaurants, riders, jwt);
    }

    static String url(UUID riderId) {
        return "/api/riders/" + riderId + "/location";
    }

    static String body(GeoPoint p) {
        return String.format(Locale.ROOT, "{\"lat\": %s, \"lng\": %s}", p.lat(), p.lng());
    }

    private ResultActions ping(Actor caller, UUID riderId, String body) throws Exception {
        var request = post(url(riderId)).contentType(MediaType.APPLICATION_JSON).content(body);
        if (caller != null) {
            request = request.header(HttpHeaders.AUTHORIZATION, caller.bearer());
        }
        return mvc.perform(request);
    }

    private GeoPoint storedPosition(UUID riderId) {
        Point p = redis.opsForGeo().position(RiderLocationStore.GEO_KEY, riderId.toString()).getFirst();
        return p == null ? null : new GeoPoint(p.getY(), p.getX());
    }

    private Double lastSeen(UUID riderId) {
        return redis.opsForZSet().score(RiderLocationStore.LAST_SEEN_KEY, riderId.toString());
    }

    @Test
    void theOwnerPingIsStoredInGeoAndLastSeenAndReturns204() throws Exception {
        Actor rider = world.rider();

        ping(rider, rider.id(), body(here))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        GeoPoint stored = storedPosition(rider.id());
        assertThat(stored).isNotNull();
        assertThat(stored.lat()).isCloseTo(here.lat(), within(COORDINATE_PRECISION));
        assertThat(stored.lng()).isCloseTo(here.lng(), within(COORDINATE_PRECISION));
        assertThat(lastSeen(rider.id())).isCloseTo(clock.millis(), within(5_000.0));
    }

    @Test
    void aLaterPingMovesTheRider() throws Exception {
        Actor rider = world.rider();
        GeoPoint next = here.destination(90, 250);

        ping(rider, rider.id(), body(here)).andExpect(status().isNoContent());
        ping(rider, rider.id(), body(next)).andExpect(status().isNoContent());

        assertThat(storedPosition(rider.id()).distanceMeters(next)).isLessThan(2);
    }

    @Test
    void aPingForAnotherRidersIdIsForbiddenAndStoresNothing() throws Exception {
        Actor caller = world.rider();
        Actor victim = world.rider();

        ping(caller, victim.id(), body(here))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(storedPosition(victim.id())).isNull();
        assertThat(lastSeen(victim.id())).isNull();
    }

    @Test
    void aPingForAnUnknownRiderIdIsAlsoForbidden() throws Exception {
        Actor caller = world.rider();

        ping(caller, UUID.randomUUID(), body(here))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CUSTOMER", "RESTAURANT", "ADMIN"})
    void nonRidersAreForbidden(String role) throws Exception {
        Actor rider = world.rider();
        Actor caller = switch (role) {
            case "CUSTOMER" -> world.customer();
            case "RESTAURANT" -> world.restaurant();
            default -> world.admin();
        };

        ping(caller, rider.id(), body(here))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(storedPosition(rider.id())).isNull();
    }

    @Test
    void noTokenIs401() throws Exception {
        Actor rider = world.rider();

        ping(null, rider.id(), body(here))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void theOwnershipCheckComesBeforeBodyValidation() throws Exception {
        Actor caller = world.rider();

        ping(caller, world.rider().id(), "not json").andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"lng\": 77.5}                | lat",
            "{\"lat\": 12.9}                | lng",
            "{\"lat\": null, \"lng\": 77.5} | lat",
            "{\"lat\": 90.0001, \"lng\": 0} | lat",
            "{\"lat\": 91, \"lng\": 0}      | lat",
            "{\"lat\": -91, \"lng\": 0}     | lat",
            "{\"lat\": 0, \"lng\": 181}     | lng",
            "{\"lat\": 0, \"lng\": -181}    | lng",
            "{}                             | lat"})
    void badCoordinatesAre400ValidationFailed(String body, String field) throws Exception {
        Actor rider = world.rider();

        ping(rider, rider.id(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.hasItem(field)));
        assertThat(storedPosition(rider.id())).isNull();
    }

    @ParameterizedTest
    @ValueSource(doubles = {85.06, -85.06, 89, -90})
    void latitudesRedisGeoCannotIndexAre400OnLat(double lat) throws Exception {
        Actor rider = world.rider();

        ping(rider, rider.id(), String.format(Locale.ROOT, "{\"lat\": %s, \"lng\": 10}", lat))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("lat"));
        assertThat(storedPosition(rider.id())).isNull();
    }

    @Test
    void theRangeEdgesAreAccepted() throws Exception {
        Actor rider = world.rider();

        ping(rider, rider.id(), "{\"lat\": 85.05, \"lng\": 180}").andExpect(status().isNoContent());
        ping(rider, rider.id(), "{\"lat\": -85.05, \"lng\": -180}").andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not json", "{\"lat\": 1,", "null", "[1, 2]", "{\"lat\": \"north\", \"lng\": 1}"})
    void malformedBodiesAre400MalformedRequest(String body) throws Exception {
        Actor rider = world.rider();

        ping(rider, rider.id(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void aNonUuidRiderIdIs400() throws Exception {
        Actor rider = world.rider();

        mvc.perform(post("/api/riders/not-a-uuid/location")
                        .header(HttpHeaders.AUTHORIZATION, rider.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body(here)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownFieldsAreIgnored() throws Exception {
        Actor rider = world.rider();

        ping(rider, rider.id(), "{\"lat\": 1.5, \"lng\": 2.5, \"heading\": 90}").andExpect(status().isNoContent());
    }

    @Test
    void aSweptRiderIsBackOnlineWithItsNextPing() throws Exception {
        Actor rider = world.rider();
        ping(rider, rider.id(), body(here)).andExpect(status().isNoContent());
        new OfflineSweeper(store, DEFAULT_PROPERTIES, clockAt(clock.instant().plusSeconds(61))).sweep();
        assertThat(storedPosition(rider.id())).isNull();

        ping(rider, rider.id(), body(here)).andExpect(status().isNoContent());

        assertThat(nearby.within(here, 100, 10)).extracting(NearbyRider::riderId).contains(rider.id());
    }

    @Test
    void aPingPublishesRiderLocationUpdated() throws Exception {
        Actor rider = world.rider();

        ping(rider, rider.id(), body(here)).andExpect(status().isNoContent());

        List<RiderLocationUpdated> published = events.stream(RiderLocationUpdated.class)
                .filter(e -> e.riderId().equals(rider.id()))
                .toList();
        assertThat(published).hasSize(1);
        RiderLocationUpdated event = published.getFirst();
        assertThat(event.point()).isEqualTo(here);
        assertThat(event.at().toEpochMilli()).isEqualTo(lastSeen(rider.id()).longValue());
    }

    @Test
    void aPingIsPublishedOnTheRiderLocChannelAsSnakeCaseJson() throws Exception {
        Actor rider = world.rider();
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener((message, pattern) -> received.add(new String(message.getBody(),
                StandardCharsets.UTF_8)), new ChannelTopic(RiderLocationStore.LOCATION_CHANNEL));
        container.afterPropertiesSet();
        container.start();
        try {
            ping(rider, rider.id(), body(here)).andExpect(status().isNoContent());

            String json = pollFor(received, rider.id());
            assertThat(JsonPath.<java.util.Map<String, Object>>read(json, "$"))
                    .containsOnlyKeys("rider_id", "lat", "lng", "at");
            assertThat(((Number) JsonPath.read(json, "$.lat")).doubleValue()).isEqualTo(here.lat());
            assertThat(((Number) JsonPath.read(json, "$.lng")).doubleValue()).isEqualTo(here.lng());
            assertThat(((Number) JsonPath.read(json, "$.at")).longValue())
                    .isEqualTo(lastSeen(rider.id()).longValue());
        } finally {
            container.stop();
            container.destroy();
        }
    }

    private static String pollFor(BlockingQueue<String> received, UUID riderId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            String json = received.poll(100, TimeUnit.MILLISECONDS);
            if (json != null && json.contains(riderId.toString())) {
                return json;
            }
        }
        throw new AssertionError("No rider-loc message for " + riderId);
    }
}
