package com.tomato.live.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.order.OrderWorld.Actor;
import com.tomato.live.order.OrderWorld;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import com.tomato.live.support.IntegrationTest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** SPEC M3 / AGENTS.md: never one Postgres row per ping. Locations live only in Redis. */
@IntegrationTest
class NoPostgresWritesPerPingIT {

    private static final int PINGS = 50;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserAccounts users;
    @Autowired RestaurantDirectory restaurants;
    @Autowired RiderRegistry riders;
    @Autowired JwtService jwt;

    private Map<String, Long> rowCounts() {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.tables
                 WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY table_name""")
                .query(String.class).list();
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : tables) {
            counts.put(table, jdbc.sql("SELECT count(*) FROM \"" + table + "\"").query(Long.class).single());
        }
        return counts;
    }

    private List<Map<String, Object>> riderRows() {
        return jdbc.sql("SELECT * FROM riders ORDER BY id").query().listOfRows();
    }

    @Test
    void manyPingsWriteNoPostgresRows() throws Exception {
        OrderWorld world = new OrderWorld(jdbc, users, restaurants, riders, jwt);
        Actor rider = world.rider();
        GeoPoint start = LocationFixtures.randomCenter();
        Map<String, Long> countsBefore = rowCounts();
        List<Map<String, Object>> ridersBefore = riderRows();

        for (int i = 0; i < PINGS; i++) {
            mvc.perform(post(RiderLocationPingIT.url(rider.id()))
                            .header(HttpHeaders.AUTHORIZATION, rider.bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(RiderLocationPingIT.body(start.destination(45, i * 10.0))))
                    .andExpect(status().isNoContent());
        }

        assertThat(countsBefore).isNotEmpty();
        assertThat(rowCounts()).isEqualTo(countsBefore);
        assertThat(riderRows()).isEqualTo(ridersBefore);
    }
}
