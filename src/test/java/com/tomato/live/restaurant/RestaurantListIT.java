package com.tomato.live.restaurant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.tomato.live.auth.model.Role;
import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * GET /api/restaurants: how a customer (or a testing agent) finds something to order from. Each test builds its
 * restaurants around a random point in the southern ocean, so rows other ITs leave in the shared database never
 * fall inside its radius.
 */
@IntegrationTest
class RestaurantListIT {

    private static final double DISTANCE_TOLERANCE_KM = 0.05;
    private static final int MAX_PAGE_SIZE = 100;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserAccounts users;
    @Autowired RestaurantDirectory restaurants;
    @Autowired RiderRegistry riders;
    @Autowired JwtService jwt;

    private OrderWorld world;
    private Actor customer;
    private GeoPoint here;

    @BeforeEach
    void setUp() {
        world = new OrderWorld(jdbc, users, restaurants, riders, jwt);
        customer = world.customer();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        here = new GeoPoint(random.nextDouble(-60, -50), random.nextDouble(-170, 170));
    }

    private UUID restaurantAt(String name, double bearing, double meters) {
        UUID userId = users.createTokenOnly(Role.RESTAURANT);
        return restaurants.register(userId, name, here.destination(bearing, meters));
    }

    private MockHttpServletRequestBuilder nearHere() {
        return get("/api/restaurants")
                .param("lat", Double.toString(here.lat()))
                .param("lng", Double.toString(here.lng()));
    }

    private ResultActions as(Actor actor, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, actor.bearer()));
    }

    @Test
    void nearestComeFirstAndOnlyThoseInsideTheRadius() throws Exception {
        UUID far = restaurantAt("Far Dhaba", 90, 2_000);
        UUID near = restaurantAt("Near Cafe", 0, 500);
        restaurantAt("Outside Grill", 180, 15_000);

        as(customer, nearHere().param("radius_km", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.restaurants.length()").value(2))
                .andExpect(jsonPath("$.restaurants[0].id").value(near.toString()))
                .andExpect(jsonPath("$.restaurants[0].name").value("Near Cafe"))
                .andExpect(jsonPath("$.restaurants[0].distance_km").value(closeTo(0.5, DISTANCE_TOLERANCE_KM)))
                .andExpect(jsonPath("$.restaurants[0].location.lat").isNumber())
                .andExpect(jsonPath("$.restaurants[0].location.lng").isNumber())
                .andExpect(jsonPath("$.restaurants[1].id").value(far.toString()))
                .andExpect(jsonPath("$.restaurants[1].distance_km").value(closeTo(2.0, DISTANCE_TOLERANCE_KM)));
    }

    @Test
    void theDefaultRadiusIsTenKilometres() throws Exception {
        restaurantAt("Nine Km", 0, 9_000);
        restaurantAt("Eleven Km", 0, 11_000);

        as(customer, nearHere())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.restaurants[0].name").value("Nine Km"));
    }

    @Test
    void pagesThroughTheResults() throws Exception {
        UUID first = restaurantAt("One", 0, 100);
        UUID second = restaurantAt("Two", 0, 200);
        UUID third = restaurantAt("Three", 0, 300);

        as(customer, nearHere().param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.restaurants.length()").value(2))
                .andExpect(jsonPath("$.restaurants[0].id").value(first.toString()))
                .andExpect(jsonPath("$.restaurants[1].id").value(second.toString()));
        as(customer, nearHere().param("size", "2").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.restaurants.length()").value(1))
                .andExpect(jsonPath("$.restaurants[0].id").value(third.toString()));
    }

    @Test
    void withoutALocationItListsEveryRestaurantWithNoDistance() throws Exception {
        UUID mine = restaurantAt("Anywhere Kitchen", 0, 0);

        boolean found = false;
        for (int page = 0; !found; page++) {
            String body = as(customer, get("/api/restaurants")
                            .param("size", Integer.toString(MAX_PAGE_SIZE)).param("page", Integer.toString(page)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.restaurants[0].distance_km").value((Object) null))
                    .andReturn().getResponse().getContentAsString();
            List<String> ids = JsonPath.read(body, "$.restaurants[*].id");
            assertThat(ids).as("page %d is empty before restaurant %s was listed", page, mine).isNotEmpty();
            found = ids.contains(mine.toString());
        }
    }

    @Test
    void everyRoleCanListAndAnonymousCannot() throws Exception {
        restaurantAt("Open To All", 0, 100);
        for (Actor actor : List.of(customer, world.restaurant(), world.rider(), world.admin())) {
            as(actor, nearHere())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.restaurants[*].name").value(hasItem("Open To All")));
        }
        mvc.perform(nearHere())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void latAndLngGoTogether() throws Exception {
        as(customer, get("/api/restaurants").param("lat", "19.07"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("lng"));
        as(customer, get("/api/restaurants").param("radius_km", "5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("lat"));
    }

    @Test
    void outOfRangeParametersAreRejected() throws Exception {
        List<MockHttpServletRequestBuilder> bad = List.of(
                get("/api/restaurants").param("lat", "95").param("lng", "72"),
                get("/api/restaurants").param("lat", "19").param("lng", "181"),
                nearHere().param("radius_km", "0"),
                nearHere().param("radius_km", "51"),
                get("/api/restaurants").param("size", "0"),
                get("/api/restaurants").param("size", "101"),
                get("/api/restaurants").param("page", "-1"));
        for (MockHttpServletRequestBuilder request : bad) {
            as(customer, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors.length()").value(1));
        }
    }

    @Test
    void aNonNumberIsABadRequestInTheUsualFormat() throws Exception {
        as(customer, get("/api/restaurants").param("lat", "north").param("lng", "72"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").isString())
                .andExpect(jsonPath("$.instance").value("/api/restaurants"));
    }
}
