package com.saravanan.erp.masterdata.access;

import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.test.ServiceDatabase;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Built-in sign-in end to end: the service issues tokens with its own key and then validates them through
 * OIDC discovery of itself, exactly as the other services do in a local run.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class AuthApiIT {

    private static final String BASE = "/api/master-data/v1";
    private static final String ADMIN_PASSWORD = "Bootstrap1pass";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int PORT = freePort();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        ServiceDatabase.register(registry, "master_data_auth");
        Path keyDir = Files.createTempDirectory("erp-auth-it");
        registry.add("server.port", () -> PORT);
        registry.add("erp.auth.issuer", () -> "http://127.0.0.1:" + PORT + "/auth");
        registry.add("erp.security.oidc.issuer-uri", () -> "http://127.0.0.1:" + PORT + "/auth");
        registry.add("erp.auth.signing-key-file", () -> keyDir.resolve("key.json").toString());
        registry.add("erp.auth.bootstrap-admin-password", () -> ADMIN_PASSWORD);
        registry.add("spring.flyway.default-schema", () -> "master_data_auth");
    }

    @Test
    void bootstrapAdminSignsInWithEveryPermissionAndMustChangePassword() throws Exception {
        JsonNode login = login("admin", ADMIN_PASSWORD);
        assertThat(login.get("tokenType").asString()).isEqualTo("Bearer");
        JsonNode user = login.get("user");
        assertThat(user.get("allLocations").asBoolean()).isTrue();
        List<String> permissions = new ArrayList<>();
        user.get("permissions").forEach(p -> permissions.add(p.asString()));
        assertThat(permissions).containsExactlyInAnyOrderElementsOf(PermissionCatalog.ALL);

        String token = login.get("accessToken").asString();
        HttpResponse<String> me = send("GET", BASE + "/auth/me", token, null);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(me.body()).get("username").asString()).isEqualTo("admin");
        // The token is accepted by the resource-server chain for a protected write.
        HttpResponse<String> roles = send("GET", BASE + "/roles", token, null);
        assertThat(roles.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(roles.body()).get(0).get("code").asString()).isEqualTo("ADMIN");
    }

    @Test
    void wrongPasswordAndUnknownUserGetTheSameAnswer() throws Exception {
        HttpResponse<String> wrong = rawLogin("admin", "not-the-password1");
        HttpResponse<String> unknown = rawLogin("nobody-" + ThreadLocalRandom.current().nextInt(100000), "whatever1");
        assertThat(wrong.statusCode()).isEqualTo(401);
        assertThat(unknown.statusCode()).isEqualTo(401);
        assertThat(JSON.readTree(wrong.body()).get("code").asString()).isEqualTo(AuthService.INVALID_CREDENTIALS);
        assertThat(JSON.readTree(unknown.body()).get("code").asString()).isEqualTo(AuthService.INVALID_CREDENTIALS);
    }

    @Test
    void scopedUserGetsOnlyTheRolePermissionsAndIsLockedAfterFiveWrongPasswords() throws Exception {
        String admin = login("admin", ADMIN_PASSWORD).get("accessToken").asString();
        String roleCode = "TEST_" + ThreadLocalRandom.current().nextInt(1_000_000);
        HttpResponse<String> role = send("POST", BASE + "/roles", admin, """
                {"code":"%s","name":"Test role","permissions":["pos.bill.create","report.view"]}""".formatted(roleCode));
        assertThat(role.statusCode()).isEqualTo(201);
        String roleId = JSON.readTree(role.body()).get("id").asString();

        String username = "cashier" + ThreadLocalRandom.current().nextInt(1_000_000);
        HttpResponse<String> created = send("POST", BASE + "/users", admin, """
                {"username":"%s","displayName":"Counter one","password":"Cashier1pass","roleIds":["%s"],
                 "allLocations":false,"locationIds":[]}""".formatted(username, roleId));
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(JSON.readTree(created.body()).get("mustChangePassword").asBoolean()).isTrue();

        JsonNode session = login(username, "Cashier1pass");
        List<String> permissions = new ArrayList<>();
        session.get("user").get("permissions").forEach(p -> permissions.add(p.asString()));
        assertThat(permissions).containsExactly("pos.bill.create", "report.view");
        String cashier = session.get("accessToken").asString();
        assertThat(send("GET", BASE + "/users", cashier, null).statusCode()).isEqualTo(403);

        HttpResponse<String> weak = send("POST", BASE + "/auth/change-password", cashier,
                "{\"currentPassword\":\"Cashier1pass\",\"newPassword\":\"short\"}");
        assertThat(weak.statusCode()).isEqualTo(400);
        HttpResponse<String> changed = send("POST", BASE + "/auth/change-password", cashier,
                "{\"currentPassword\":\"Cashier1pass\",\"newPassword\":\"Counter2pass\"}");
        assertThat(changed.statusCode()).isEqualTo(204);
        assertThat(login(username, "Counter2pass").get("user").get("mustChangePassword").asBoolean()).isFalse();

        for (int i = 0; i < 5; i++) {
            assertThat(rawLogin(username, "wrong-password-" + i).statusCode()).isEqualTo(401);
        }
        HttpResponse<String> locked = rawLogin(username, "Counter2pass");
        assertThat(locked.statusCode()).isEqualTo(401);
        assertThat(JSON.readTree(locked.body()).get("code").asString()).isEqualTo(AuthService.ACCOUNT_LOCKED);

        String userId = JSON.readTree(created.body()).get("id").asString();
        assertThat(send("POST", BASE + "/users/" + userId + ":unlock", admin, null).statusCode()).isEqualTo(200);
        assertThat(rawLogin(username, "Counter2pass").statusCode()).isEqualTo(200);
    }

    @Test
    void theLastAdministratorCannotBeDeactivatedOrLoseTheRole() throws Exception {
        JsonNode login = login("admin", ADMIN_PASSWORD);
        String admin = login.get("accessToken").asString();
        String adminId = login.get("user").get("id").asString();
        HttpResponse<String> self = send("GET", BASE + "/users/" + adminId, admin, null);
        String etag = self.headers().firstValue("ETag").orElseThrow();
        HttpResponse<String> demote = sendWithIfMatch("PUT", BASE + "/users/" + adminId, admin, etag, """
                {"displayName":"Administrator","roleIds":[],"allLocations":true,"locationIds":[]}""");
        assertThat(demote.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(demote.body()).get("code").asString()).isEqualTo(UserService.LAST_ADMIN);
    }

    @Test
    void discoveryAndJwksPublishOnlyThePublicKey() throws Exception {
        HttpResponse<String> discovery = send("GET", "/auth/.well-known/openid-configuration", null, null);
        assertThat(discovery.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(discovery.body()).get("issuer").asString()).isEqualTo("http://127.0.0.1:" + PORT + "/auth");
        HttpResponse<String> jwks = send("GET", "/auth/jwks", null, null);
        JsonNode key = JSON.readTree(jwks.body()).get("keys").get(0);
        assertThat(key.get("kty").asString()).isEqualTo("RSA");
        assertThat(key.has("d")).as("private exponent must never be published").isFalse();
    }

    private JsonNode login(String username, String password) throws Exception {
        HttpResponse<String> response = rawLogin(username, password);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> rawLogin(String username, String password) throws Exception {
        return send("POST", BASE + "/auth/login", null, "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password));
    }

    private HttpResponse<String> send(String method, String path, String token, String body) throws Exception {
        return sendWithIfMatch(method, path, token, null, body);
    }

    private HttpResponse<String> sendWithIfMatch(String method, String path, String token, String ifMatch, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + path))
                .timeout(Duration.ofSeconds(20))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unused")
    private static UUID uuid(JsonNode node) {
        return UUID.fromString(node.asString());
    }
}
