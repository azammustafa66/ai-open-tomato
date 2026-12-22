package com.tomato.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.support.IntegrationTest;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnectionCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class ContextAndInfraIT {

    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mvc;
    @Autowired Clock clock;

    @Test
    void flywayAppliesV1AndCreatesUsersTable() {
        Integer applied = jdbc.sql("SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success")
                .query(Integer.class).single();
        Integer usersTable = jdbc.sql("SELECT count(*) FROM information_schema.tables WHERE table_name = 'users'")
                .query(Integer.class).single();

        assertThat(applied).isEqualTo(1);
        assertThat(usersTable).isEqualTo(1);
    }

    @Test
    void usersTableRejectsUnknownRole() {
        String insert = "INSERT INTO users(id, role) VALUES (gen_random_uuid(), :role)";

        jdbc.sql(insert).param("role", "RIDER").update();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> jdbc.sql(insert).param("role", "HACKER").update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void redisAnswersPing() {
        String pong = redis.execute(RedisConnectionCommands::ping);

        assertThat(pong).isEqualTo("PONG");
    }

    @Test
    void healthIsUpWithDbAndRedis() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void clockBeanIsUtc() {
        assertThat(clock.getZone().getId()).isEqualTo("Z");
    }
}
