package com.tomato.live.auth;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.auth.model.Role;
import com.tomato.live.auth.service.JwtService;
import com.tomato.live.support.IntegrationTest;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

/** Every role against every role-guarded probe: allowed gives 200 with the caller's identity, else 403. */
@IntegrationTest
class AccessMatrixIT {

    private static final Map<String, Set<Role>> ALLOWED = Map.of(
            "/test/roles/customer", Set.of(Role.CUSTOMER),
            "/test/roles/restaurant", Set.of(Role.RESTAURANT),
            "/test/roles/rider", Set.of(Role.RIDER),
            "/test/roles/admin", Set.of(Role.ADMIN),
            "/test/roles/customer-or-admin", Set.of(Role.CUSTOMER, Role.ADMIN),
            "/test/roles/any", Set.of(Role.values()),
            "/api/auth/me", Set.of(Role.values()));

    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;

    static Stream<Arguments> matrix() {
        return ALLOWED.entrySet().stream().flatMap(entry -> Arrays.stream(Role.values())
                .map(role -> Arguments.of(entry.getKey(), role, entry.getValue().contains(role))));
    }

    @ParameterizedTest(name = "{1} on {0} allowed={2}")
    @MethodSource("matrix")
    void roleIsAllowedOnlyWhereListed(String path, Role role, boolean allowed) throws Exception {
        UUID userId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        String token = jwt.issue(userId, role, actorId);

        var result = mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));

        if (allowed) {
            result.andExpect(status().isOk())
                    .andExpect(jsonPath("$.user_id").value(userId.toString()))
                    .andExpect(jsonPath("$.role").value(role.name()))
                    .andExpect(jsonPath("$.actor_id").value(actorId.toString()));
        } else {
            result.andExpect(status().isForbidden())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("application/problem+json")))
                    .andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.title").exists())
                    .andExpect(jsonPath("$.detail").exists())
                    .andExpect(jsonPath("$.instance").value(path))
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void roleGuardedProbesNeedAToken(Role role) throws Exception {
        mvc.perform(get("/test/roles/" + role.name().toLowerCase(Locale.ROOT)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
