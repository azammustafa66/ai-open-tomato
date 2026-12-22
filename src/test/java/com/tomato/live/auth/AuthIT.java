package com.tomato.live.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.jayway.jsonpath.JsonPath;
import com.tomato.live.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Register and login over HTTP: token envelope, persisted rows, conflicts and field-level validation errors. */
@IntegrationTest
class AuthIT {

    private static final String REGISTER = "/api/auth/register";
    private static final String LOGIN = "/api/auth/login";
    private static final String PASSWORD = "correct-horse-9-battery";
    private static final long DAY_SECONDS = 86_400;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private ResultActions postJson(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String register(String body) throws Exception {
        return postJson(REGISTER, body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String customerBody(String email, String password) {
        return """
                {"email": "%s", "password": "%s", "role": "CUSTOMER"}""".formatted(email, password);
    }

    private static void assertTokenEnvelope(String json, String role) {
        Map<String, Object> root = JsonPath.read(json, "$");
        assertThat(root).containsOnlyKeys("token", "token_type", "expires_in", "user_id", "role", "actor_id");
        assertThat(root).containsEntry("token_type", "Bearer").containsEntry("role", role);
        assertThat(((Number) root.get("expires_in")).longValue()).isEqualTo(DAY_SECONDS);
        assertThat((String) root.get("token")).isNotBlank();
    }

    private void assertMeMatches(String json) throws Exception {
        String token = JsonPath.read(json, "$.token");
        mvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(JsonPath.<String>read(json, "$.user_id")))
                .andExpect(jsonPath("$.role").value(JsonPath.<String>read(json, "$.role")))
                .andExpect(jsonPath("$.actor_id").value(JsonPath.<String>read(json, "$.actor_id")));
    }

    private static UUID uuidAt(String json, String path) {
        return UUID.fromString(JsonPath.read(json, path));
    }

    @Test
    void customerRegistersWithHashedPasswordAndActorIdIsTheUserId() throws Exception {
        String email = uniqueEmail();

        String json = register(customerBody(email, PASSWORD));

        assertTokenEnvelope(json, "CUSTOMER");
        assertThat(uuidAt(json, "$.actor_id")).isEqualTo(uuidAt(json, "$.user_id"));
        Map<String, Object> row = jdbc.sql("SELECT email, password_hash, role FROM users WHERE id = :id")
                .param("id", uuidAt(json, "$.user_id")).query().singleRow();
        assertThat(row).containsEntry("email", email).containsEntry("role", "CUSTOMER");
        assertThat((String) row.get("password_hash")).startsWith("$2").doesNotContain(PASSWORD);
        assertMeMatches(json);
    }

    @Test
    void restaurantRegistersWithItsOwnRowAndActorIdIsTheRestaurantId() throws Exception {
        String json = register("""
                {"email": "%s", "password": "%s", "role": "RESTAURANT",
                 "name": "Dosa Corner", "location": {"lat": 12.97, "lng": 77.59}}""".formatted(uniqueEmail(), PASSWORD));

        assertTokenEnvelope(json, "RESTAURANT");
        Map<String, Object> row = jdbc.sql("SELECT user_id, name FROM restaurants WHERE id = :id")
                .param("id", uuidAt(json, "$.actor_id")).query().singleRow();
        assertThat(row.get("user_id")).isEqualTo(uuidAt(json, "$.user_id"));
        assertThat(row).containsEntry("name", "Dosa Corner");
        assertMeMatches(json);
    }

    @Test
    void riderRegistersWithDefaultCapacityTwo() throws Exception {
        String json = register("""
                {"email": "%s", "password": "%s", "role": "RIDER"}""".formatted(uniqueEmail(), PASSWORD));

        assertTokenEnvelope(json, "RIDER");
        Map<String, Object> row = jdbc.sql("SELECT user_id, capacity FROM riders WHERE id = :id")
                .param("id", uuidAt(json, "$.actor_id")).query().singleRow();
        assertThat(row.get("user_id")).isEqualTo(uuidAt(json, "$.user_id"));
        assertThat(((Number) row.get("capacity")).intValue()).isEqualTo(2);
        assertMeMatches(json);
    }

    @Test
    void riderRegistersWithCustomCapacity() throws Exception {
        String json = register("""
                {"email": "%s", "password": "%s", "role": "RIDER", "capacity": 5}""".formatted(uniqueEmail(), PASSWORD));

        Integer capacity = jdbc.sql("SELECT capacity FROM riders WHERE id = :id")
                .param("id", uuidAt(json, "$.actor_id")).query(Integer.class).single();
        assertThat(capacity).isEqualTo(5);
    }

    @Test
    void emailIsStoredLowercaseAndDuplicateInAnyCaseIsConflict() throws Exception {
        String local = "Mixed.Case-" + UUID.randomUUID();
        String json = register(customerBody(local + "@Example.COM", PASSWORD));

        String stored = jdbc.sql("SELECT email FROM users WHERE id = :id")
                .param("id", uuidAt(json, "$.user_id")).query(String.class).single();
        assertThat(stored).isEqualTo(local.toLowerCase(Locale.ROOT) + "@example.com");

        postJson(REGISTER, customerBody(local.toUpperCase(Locale.ROOT) + "@example.com", PASSWORD))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"))
                .andExpect(jsonPath("$.instance").value(REGISTER));
    }

    @Test
    void conflictingRiderRegistrationLeavesNoRiderRow() throws Exception {
        String email = uniqueEmail();
        register(customerBody(email, PASSWORD));
        Integer ridersBefore = jdbc.sql("SELECT count(*) FROM riders").query(Integer.class).single();

        postJson(REGISTER, """
                {"email": "%s", "password": "%s", "role": "RIDER"}""".formatted(email, PASSWORD))
                .andExpect(status().isConflict());

        Integer users = jdbc.sql("SELECT count(*) FROM users WHERE email = :email")
                .param("email", email).query(Integer.class).single();
        Integer ridersAfter = jdbc.sql("SELECT count(*) FROM riders").query(Integer.class).single();
        assertThat(users).isEqualTo(1);
        assertThat(ridersAfter).isEqualTo(ridersBefore);
    }

    static Stream<Arguments> invalidRegistrations() {
        String email = "\"email\": \"valid@example.com\"";
        String pwd = "\"password\": \"" + PASSWORD + "\"";
        String loc = "\"location\": {\"lat\": 12.9, \"lng\": 77.5}";
        return Stream.of(
                Arguments.of("missing email", "{" + pwd + ", \"role\": \"CUSTOMER\"}", "email"),
                Arguments.of("bad email", "{\"email\": \"not-an-email\", " + pwd + ", \"role\": \"CUSTOMER\"}", "email"),
                Arguments.of("missing password", "{" + email + ", \"role\": \"CUSTOMER\"}", "password"),
                Arguments.of("short password", "{" + email + ", \"password\": \"short-pw-1\", \"role\": \"CUSTOMER\"}", "password"),
                Arguments.of("no digit", "{" + email + ", \"password\": \"no-digits-in-this-one\", \"role\": \"CUSTOMER\"}", "password"),
                Arguments.of("no letter", "{" + email + ", \"password\": \"123456789012345\", \"role\": \"CUSTOMER\"}", "password"),
                Arguments.of("over 72 bytes", "{" + email + ", \"password\": \"a1" + "x".repeat(71) + "\", \"role\": \"CUSTOMER\"}", "password"),
                Arguments.of("multibyte over 72 bytes", "{" + email + ", \"password\": \"1" + "é".repeat(36) + "\", \"role\": \"CUSTOMER\"}", "password"),
                Arguments.of("missing role", "{" + email + ", " + pwd + "}", "role"),
                Arguments.of("admin role", "{" + email + ", " + pwd + ", \"role\": \"ADMIN\"}", "role"),
                Arguments.of("unknown role", "{" + email + ", " + pwd + ", \"role\": \"HACKER\"}", "role"),
                Arguments.of("restaurant without name", "{" + email + ", " + pwd + ", \"role\": \"RESTAURANT\", " + loc + "}", "name"),
                Arguments.of("restaurant without location", "{" + email + ", " + pwd + ", \"role\": \"RESTAURANT\", \"name\": \"X\"}", "location"),
                Arguments.of("restaurant lat out of range", "{" + email + ", " + pwd + ", \"role\": \"RESTAURANT\", \"name\": \"X\", "
                        + "\"location\": {\"lat\": 91, \"lng\": 77.5}}", "location.lat"),
                Arguments.of("capacity zero", "{" + email + ", " + pwd + ", \"role\": \"RIDER\", \"capacity\": 0}", "capacity"),
                Arguments.of("capacity eleven", "{" + email + ", " + pwd + ", \"role\": \"RIDER\", \"capacity\": 11}", "capacity"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRegistrations")
    void invalidRegistrationIsFieldLevelValidationProblem(String name, String body, String field) throws Exception {
        postJson(REGISTER, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.instance").value(REGISTER))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem(field)));
    }

    @Test
    void malformedRegisterBodyIsMalformedRequest() throws Exception {
        postJson(REGISTER, "{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void loginReturnsTheSameEnvelopeAndIsCaseInsensitiveOnEmail() throws Exception {
        String email = uniqueEmail();
        String registered = register("""
                {"email": "%s", "password": "%s", "role": "RIDER", "capacity": 3}""".formatted(email, PASSWORD));

        String json = postJson(LOGIN, """
                {"email": "%s", "password": "%s"}""".formatted(email.toUpperCase(Locale.ROOT), PASSWORD))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertTokenEnvelope(json, "RIDER");
        assertThat(uuidAt(json, "$.user_id")).isEqualTo(uuidAt(registered, "$.user_id"));
        assertThat(uuidAt(json, "$.actor_id")).isEqualTo(uuidAt(registered, "$.actor_id"));
        assertMeMatches(json);
    }

    @Test
    void loginAsRestaurantCarriesTheRestaurantId() throws Exception {
        String email = uniqueEmail();
        String registered = register("""
                {"email": "%s", "password": "%s", "role": "RESTAURANT",
                 "name": "Idli House", "location": {"lat": 12.9, "lng": 77.6}}""".formatted(email, PASSWORD));

        postJson(LOGIN, """
                {"email": "%s", "password": "%s"}""".formatted(email, PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actor_id").value(JsonPath.<String>read(registered, "$.actor_id")));
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameUnauthorizedProblem() throws Exception {
        String email = uniqueEmail();
        register(customerBody(email, PASSWORD));

        String wrongPassword = postJson(LOGIN, """
                {"email": "%s", "password": "wrong-password-123"}""".formatted(email))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.instance").value(LOGIN))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String unknownEmail = postJson(LOGIN, """
                {"email": "%s", "password": "%s"}""".formatted(uniqueEmail(), PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(JsonPath.<String>read(wrongPassword, "$.detail")).isEqualTo(JsonPath.read(unknownEmail, "$.detail"));
    }

    @Test
    void tokenOnlyUserWithoutPasswordCannotLogIn() throws Exception {
        String email = uniqueEmail();
        jdbc.sql("INSERT INTO users (id, email, role) VALUES (:id, :email, 'CUSTOMER')")
                .param("id", UUID.randomUUID()).param("email", email).update();

        postJson(LOGIN, """
                {"email": "%s", "password": "%s"}""".formatted(email, PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    static Stream<Arguments> invalidLogins() {
        return Stream.of(
                Arguments.of("{\"password\": \"whatever-123\"}", "email"),
                Arguments.of("{\"email\": \"\", \"password\": \"whatever-123\"}", "email"),
                Arguments.of("{\"email\": \"not-an-email\", \"password\": \"whatever-123\"}", "email"),
                Arguments.of("{\"email\": \"a@example.com\"}", "password"),
                Arguments.of("{\"email\": \"a@example.com\", \"password\": \"\"}", "password"));
    }

    @ParameterizedTest
    @MethodSource("invalidLogins")
    void invalidLoginIsFieldLevelValidationProblem(String body, String field) throws Exception {
        postJson(LOGIN, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem(field)));
    }

    @Test
    void seededAdminCanLogInAndExistsOnce() throws Exception {
        String json = postJson(LOGIN, """
                {"email": "%s", "password": "%s"}""".formatted(IntegrationTest.ADMIN_EMAIL, IntegrationTest.ADMIN_PASSWORD))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertTokenEnvelope(json, "ADMIN");
        assertThat(uuidAt(json, "$.actor_id")).isEqualTo(uuidAt(json, "$.user_id"));
        Integer admins = jdbc.sql("SELECT count(*) FROM users WHERE email = :email AND role = 'ADMIN'")
                .param("email", IntegrationTest.ADMIN_EMAIL).query(Integer.class).single();
        assertThat(admins).isEqualTo(1);
    }
}
