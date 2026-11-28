package com.saravanan.erp.masterdata.events;

import static com.saravanan.erp.platform.security.PermissionCatalog.ORG_LEGAL_ENTITY_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.ORG_LOCATION_MANAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.events.HttpEventTransport;
import com.saravanan.erp.platform.events.OutboxRelay;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Outbox to consumer over the HTTP transport: the service delivers its own events to itself, so the test
 * covers relay ordering, the shared token, the dispatcher and exactly-once handling of a redelivery.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class EventPipelineIT {

    private static final String TOKEN = "it_event_token_123";
    private static final int PORT = freePort();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();
    static final List<UUID> RECEIVED = new CopyOnWriteArrayList<>();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Autowired
    private OutboxRelay relay;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "master_data_events");
        TestIdentityProvider.register(registry);
        registry.add("spring.flyway.default-schema", () -> "master_data_events");
        registry.add("server.port", () -> PORT);
        registry.add("erp.events.transport", () -> "http");
        registry.add("erp.events.token", () -> TOKEN);
        registry.add("erp.events.subscribers", () -> "http://127.0.0.1:" + PORT);
    }

    @TestConfiguration
    static class RecordingHandler {
        @Bean
        EventHandler locationRecorder() {
            return new EventHandler() {
                public String eventType() {
                    return "org.location.changed";
                }

                public int eventVersion() {
                    return 1;
                }

                public void handle(EventEnvelope event) {
                    RECEIVED.add(UUID.fromString(event.data().get("locationId").asString()));
                }
            };
        }
    }

    @Test
    void publishesEveryLocationEventOnceAndIgnoresRedelivery() throws Exception {
        String token = IDP.token(UUID.randomUUID(), ORG_LEGAL_ENTITY_MANAGE, ORG_LOCATION_MANAGE);
        String code = "EV" + ThreadLocalRandom.current().nextInt(100000);
        HttpResponse<String> entity = send("/api/master-data/v1/legal-entities", token, null,
                "{\"code\":\"%s\",\"legalName\":\"Events Ltd\",\"pan\":\"%s\",\"fyStartMonth\":4}".formatted(code, pan()));
        assertThat(entity.statusCode()).isEqualTo(201);
        String entityId = JSON.readTree(entity.body()).get("id").asString();
        HttpResponse<String> site = send("/api/master-data/v1/locations", token, null, """
                {"code":"%s","name":"Events branch","locationType":"BRANCH","legalEntityId":"%s","stateCode":"33",
                 "address":{"line1":"1 Main Road","city":"Chennai","pincode":"600001"},"stockHolding":true}""".formatted(code, entityId));
        assertThat(site.statusCode()).isEqualTo(201);
        JsonNode created = JSON.readTree(site.body());

        while (relay.runOnce() > 0) {
            // drain
        }
        assertThat(RECEIVED).contains(UUID.fromString(created.get("id").asString()));
        assertThat(RECEIVED.stream().filter(id -> id.toString().equals(created.get("id").asString())).count()).isEqualTo(1);
        assertThat(unpublished()).isZero();

        String payload;
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser("master_data_events");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT CAST(payload AS CHAR) FROM outbox_event WHERE event_type = 'org.location.changed' ORDER BY created_at LIMIT 1")) {
            rs.next();
            payload = rs.getString(1);
        }
        int before = RECEIVED.size();
        assertThat(send(HttpEventTransport.PATH, null, TOKEN, payload).statusCode()).isEqualTo(204);
        assertThat(RECEIVED).hasSize(before);

        assertThat(send(HttpEventTransport.PATH, null, "wrong-token", payload).statusCode()).isEqualTo(401);
        assertThat(send(HttpEventTransport.PATH, null, null, payload).statusCode()).isEqualTo(401);
    }

    private static long unpublished() throws Exception {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser("master_data_events");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM outbox_event WHERE published_at IS NULL")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private HttpResponse<String> send(String path, String bearer, String eventToken, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (eventToken != null) {
            request.header(HttpEventTransport.TOKEN_HEADER, eventToken);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String pan() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder pan = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            pan.append((char) ('A' + random.nextInt(26)));
        }
        pan.append(String.format(Locale.ROOT, "%04d", random.nextInt(10_000)));
        return pan.append((char) ('A' + random.nextInt(26))).toString();
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
