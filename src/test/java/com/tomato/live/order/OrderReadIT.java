package com.tomato.live.order;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** GET /api/orders/{id}: visible to the order's customer, restaurant and assigned rider, and to admins. */
@IntegrationTest
class OrderReadIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserAccounts users;
    @Autowired RestaurantDirectory restaurants;
    @Autowired RiderRegistry riders;
    @Autowired JwtService jwt;

    private OrderWorld world;
    private Actor customer;
    private Actor restaurant;
    private Actor rider;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        world = new OrderWorld(jdbc, users, restaurants, riders, jwt);
        customer = world.customer();
        restaurant = world.restaurant();
        rider = world.rider();
        orderId = world.insertOrder(customer, restaurant, rider, OrderStatus.READY, "PAID");
    }

    private ResultActions read(Actor actor, UUID id) throws Exception {
        return mvc.perform(get("/api/orders/{id}", id).header(HttpHeaders.AUTHORIZATION, actor.bearer()));
    }

    @Test
    void everyPartyAndAdminSeeTheOrder() throws Exception {
        for (Actor actor : List.of(customer, restaurant, rider, world.admin())) {
            read(actor, orderId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(orderId.toString()))
                    .andExpect(jsonPath("$.status").value("READY"))
                    .andExpect(jsonPath("$.payment_status").value("PAID"))
                    .andExpect(jsonPath("$.total").value(10.0))
                    .andExpect(jsonPath("$.customer_id").value(customer.id().toString()))
                    .andExpect(jsonPath("$.restaurant_id").value(restaurant.id().toString()))
                    .andExpect(jsonPath("$.rider_id").value(rider.id().toString()))
                    .andExpect(jsonPath("$.items.length()").value(0))
                    .andExpect(jsonPath("$.delivery").value((Object) null));
        }
    }

    @Test
    void nonPartiesGetNotFound() throws Exception {
        for (Actor stranger : List.of(world.customer(), world.restaurant(), world.rider())) {
            read(stranger, orderId)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"))
                    .andExpect(jsonPath("$.instance").value("/api/orders/" + orderId));
        }
    }

    @Test
    void unknownOrderIsNotFound() throws Exception {
        read(world.admin(), UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }

    @Test
    void anonymousCallerIsUnauthorized() throws Exception {
        mvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
