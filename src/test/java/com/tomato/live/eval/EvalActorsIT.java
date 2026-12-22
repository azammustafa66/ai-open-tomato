package com.tomato.live.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.jayway.jsonpath.JsonPath;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class EvalActorsIT {

    private static final String URL = "/api/eval/actors";
    private static final GeoPoint NEAR = new GeoPoint(12.9716, 77.5946);
    private static final String FULL_BODY = """
            {"riders": 3, "restaurants": 2, "customers": 4,
             "near": {"lat": 12.9716, "lng": 77.5946}, "rider_capacity": 2}""";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired Clock clock;
    @Value("${tomato.jwt.secret}") String jwtSecret;

    private String postActors(String body) throws Exception {
        return mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private JwtDecoder decoder() {
        var key = new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    }

    @Test
    void responseMatchesTheSpecContractExactly() throws Exception {
        String json = postActors(FULL_BODY);

        Map<String, Object> root = JsonPath.read(json, "$");
        List<Map<String, Object>> riders = JsonPath.read(json, "$.riders");
        List<Map<String, Object>> restaurants = JsonPath.read(json, "$.restaurants");
        List<Map<String, Object>> customers = JsonPath.read(json, "$.customers");

        assertThat(root).containsOnlyKeys("riders", "restaurants", "customers");
        assertThat(riders).hasSize(3).allSatisfy(r -> {
            assertThat(r).containsOnlyKeys("id", "token", "capacity");
            assertThat(r.get("capacity")).isEqualTo(2);
        });
        assertThat(restaurants).hasSize(2).allSatisfy(r -> assertThat(r).containsOnlyKeys("id", "token"));
        assertThat(customers).hasSize(4).allSatisfy(c -> assertThat(c).containsOnlyKeys("id", "token"));
    }

    @Test
    void ridersArePersistedWithCapacityEmptyLoadAndRiderRole() throws Exception {
        String json = postActors(FULL_BODY);

        for (String id : JsonPath.<List<String>>read(json, "$.riders[*].id")) {
            Map<String, Object> row = jdbc.sql("""
                    SELECT r.capacity, r.load, u.role FROM riders r JOIN users u ON u.id = r.user_id
                     WHERE r.id = :id""").param("id", UUID.fromString(id)).query().singleRow();
            assertThat(row).containsEntry("capacity", 2).containsEntry("load", 0).containsEntry("role", "RIDER");
        }
    }

    @Test
    void restaurantsArePersistedWithin500mOfNear() throws Exception {
        String json = postActors(FULL_BODY);

        for (String id : JsonPath.<List<String>>read(json, "$.restaurants[*].id")) {
            Map<String, Object> row = jdbc.sql("""
                    SELECT r.lat, r.lng, r.name, u.role FROM restaurants r JOIN users u ON u.id = r.user_id
                     WHERE r.id = :id""").param("id", UUID.fromString(id)).query().singleRow();
            GeoPoint at = new GeoPoint((Double) row.get("lat"), (Double) row.get("lng"));
            assertThat(at.distanceMeters(NEAR)).isLessThanOrEqualTo(500.5);
            assertThat(row).containsEntry("role", "RESTAURANT");
            assertThat((String) row.get("name")).isNotBlank();
        }
    }

    @Test
    void customersAreUsersWithCustomerRole() throws Exception {
        String json = postActors(FULL_BODY);

        for (String id : JsonPath.<List<String>>read(json, "$.customers[*].id")) {
            String role = jdbc.sql("SELECT role FROM users WHERE id = :id")
                    .param("id", UUID.fromString(id)).query(String.class).single();
            assertThat(role).isEqualTo("CUSTOMER");
        }
    }

    @Test
    void tokensAreSignedAndCarryRoleActorIdAndOwningUser() throws Exception {
        String json = postActors(FULL_BODY);
        JwtDecoder decoder = decoder();

        Map<String, String> roleByPath = Map.of("riders", "RIDER", "restaurants", "RESTAURANT", "customers", "CUSTOMER");
        for (var entry : roleByPath.entrySet()) {
            List<Map<String, Object>> actors = JsonPath.read(json, "$." + entry.getKey());
            for (Map<String, Object> actor : actors) {
                Jwt token = decoder.decode((String) actor.get("token"));
                assertThat(token.getClaimAsString("role")).isEqualTo(entry.getValue());
                assertThat(token.getClaimAsString("actor_id")).isEqualTo(actor.get("id"));
                assertThat(token.getSubject()).isEqualTo(owningUserId(entry.getKey(), (String) actor.get("id")));
            }
        }
    }

    private String owningUserId(String kind, String actorId) {
        if (kind.equals("customers")) {
            return actorId;
        }
        return jdbc.sql("SELECT user_id FROM " + kind + " WHERE id = :id")
                .param("id", UUID.fromString(actorId)).query(UUID.class).single().toString();
    }

    @Test
    void ridersAreSeededIntoRedisWithin2kmAndSeenNow() throws Exception {
        String json = postActors(FULL_BODY);
        long nowMs = clock.millis();

        for (String id : JsonPath.<List<String>>read(json, "$.riders[*].id")) {
            List<Point> pos = redis.opsForGeo().position("riders:geo", id);
            assertThat(pos).hasSize(1).doesNotContainNull();
            GeoPoint at = new GeoPoint(pos.getFirst().getY(), pos.getFirst().getX());
            assertThat(at.distanceMeters(NEAR)).isLessThanOrEqualTo(2_001);

            Double lastSeen = redis.opsForZSet().score("riders:last_seen", id);
            assertThat(lastSeen).isNotNull();
            assertThat(lastSeen).isCloseTo(nowMs, within(5_000.0));
        }
    }

    @Test
    void everyCallCreatesFreshUniqueIds() throws Exception {
        String first = postActors(FULL_BODY);
        String second = postActors(FULL_BODY);

        Set<String> ids = new HashSet<>();
        for (String json : List.of(first, second)) {
            ids.addAll(JsonPath.read(json, "$..id"));
        }
        assertThat(ids).hasSize(2 * (3 + 2 + 4));
    }

    @Test
    void missingCountsMeanZeroAndCapacityDefaultsToTwo() throws Exception {
        String json = postActors("""
                {"riders": 1, "near": {"lat": 12.9716, "lng": 77.5946}}""");

        assertThat(JsonPath.<Integer>read(json, "$.riders[0].capacity")).isEqualTo(2);
        assertThat(JsonPath.<List<?>>read(json, "$.restaurants")).isEmpty();
        assertThat(JsonPath.<List<?>>read(json, "$.customers")).isEmpty();
    }

    @Test
    void customCapacityIsStoredAndReturned() throws Exception {
        String json = postActors("""
                {"riders": 1, "near": {"lat": 12.9716, "lng": 77.5946}, "rider_capacity": 5}""");

        String id = JsonPath.read(json, "$.riders[0].id");
        Integer stored = jdbc.sql("SELECT capacity FROM riders WHERE id = :id")
                .param("id", UUID.fromString(id)).query(Integer.class).single();
        assertThat(JsonPath.<Integer>read(json, "$.riders[0].capacity")).isEqualTo(5);
        assertThat(stored).isEqualTo(5);
    }

    static Stream<Arguments> invalidBodies() {
        String near = "\"near\": {\"lat\": 12.9, \"lng\": 77.5}";
        return Stream.of(
                Arguments.of("{\"riders\": -1, " + near + "}", "riders"),
                Arguments.of("{\"riders\": 1001, " + near + "}", "riders"),
                Arguments.of("{\"restaurants\": -1, " + near + "}", "restaurants"),
                Arguments.of("{\"customers\": 1001, " + near + "}", "customers"),
                Arguments.of("{\"rider_capacity\": 0, " + near + "}", "rider_capacity"),
                Arguments.of("{\"rider_capacity\": 11, " + near + "}", "rider_capacity"),
                Arguments.of("{\"riders\": 1}", "near"),
                Arguments.of("{\"near\": {\"lat\": 90.5, \"lng\": 77.5}}", "near.lat"),
                Arguments.of("{\"near\": {\"lat\": 12.9, \"lng\": -180.5}}", "near.lng"),
                Arguments.of("{\"near\": {\"lng\": 77.5}}", "near.lat"));
    }

    @ParameterizedTest
    @MethodSource("invalidBodies")
    void invalidInputIsRejectedWithFieldLevelProblem(String body, String field) throws Exception {
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.hasItem(field)));
    }
}
