package com.saravanan.erp.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

/**
 * Checks every service must pass against a real MySQL 8.4: migrations apply, the runtime user has
 * least-privilege table grants (L6), CHECK constraints are enforced, and the HTTP surface is health-only
 * until the identity provider is wired in.
 *
 * <p>Subclasses add {@code @SpringBootTest(webEnvironment = RANDOM_PORT)} and a
 * {@code @DynamicPropertySource} that calls {@link ServiceDatabase#register}.
 */
public abstract class AbstractServiceSchemaIT {

    private static final int ER_TABLEACCESS_DENIED = 1142;
    private static final int ER_CHECK_CONSTRAINT_VIOLATED = 3819;

    private static final List<String> TECHNICAL_TABLES = List.of(
            "audit_log", "document_counter", "document_series", "idempotency_request",
            "outbox_event", "outbox_event_archive", "outbox_relay_lease", "processed_event");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Autowired
    private Environment environment;

    /** The schema this service owns, for example {@code master_data}. */
    protected abstract String schema();

    @Test
    void flywayAppliesTheTechnicalTablesInTheServiceSchema() throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(schema())) {
            assertThat(tablesIn(connection)).containsAll(TECHNICAL_TABLES);
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery(
                         "SELECT version, success FROM flyway_schema_history WHERE version = '1'")) {
                assertThat(rs.next()).as("V1 recorded in flyway_schema_history").isTrue();
                assertThat(rs.getBoolean("success")).isTrue();
            }
        }
    }

    @Test
    void runtimeUserCanAppendAuditRowsButNeverDeleteOrDropThem() throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(schema())) {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO audit_log (id, entity_type, entity_id, action, actor_id, correlation_id, created_at) "
                            + "VALUES (UUID_TO_BIN(?), 'TEST', UUID_TO_BIN(?), 'CREATE', UUID_TO_BIN(?), 'it', UTC_TIMESTAMP(6))")) {
                insert.setString(1, UUID.randomUUID().toString());
                insert.setString(2, UUID.randomUUID().toString());
                insert.setString(3, UUID.randomUUID().toString());
                assertThat(insert.executeUpdate()).isEqualTo(1);
            }
            assertDenied(connection, "DELETE FROM audit_log");
            assertDenied(connection, "UPDATE audit_log SET remarks = 'changed'");
            assertDenied(connection, "DROP TABLE audit_log");
            assertDenied(connection, "ALTER TABLE audit_log ADD COLUMN x INT");
            assertDenied(connection, "DELETE FROM outbox_event_archive");
            assertDenied(connection, "DELETE FROM flyway_schema_history");
        }
    }

    @Test
    void runtimeUserCanCleanUpExpiredIdempotencyRows() throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(schema())) {
            String key = "it-" + UUID.randomUUID();
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO idempotency_request (idempotency_key, request_hash, created_at, expires_at) "
                            + "VALUES (?, UNHEX(SHA2('body', 256)), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) + INTERVAL 30 DAY)")) {
                insert.setString(1, key);
                insert.executeUpdate();
            }
            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM idempotency_request WHERE idempotency_key = ?")) {
                delete.setString(1, key);
                assertThat(delete.executeUpdate()).isEqualTo(1);
            }
        }
    }

    @Test
    void runtimeUserHasNoSchemaWideOrGlobalPrivileges() throws SQLException {
        List<String> grants = new ArrayList<>();
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(schema());
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SHOW GRANTS FOR CURRENT_USER()")) {
            while (rs.next()) {
                grants.add(rs.getString(1));
            }
        }
        assertThat(grants)
                .filteredOn(grant -> grant.contains(" ON *.* "))
                .allSatisfy(grant -> assertThat(grant).startsWith("GRANT USAGE ON *.*"));
        assertThat(grants).noneMatch(grant -> grant.contains("ON `" + schema() + "`.*"));
    }

    @Test
    void checkConstraintsRejectValuesOutsideTheDesign() throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(schema());
             Statement statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.executeUpdate(
                    "INSERT INTO document_series (id, document_type, format_pattern, reset_policy, is_active, "
                            + "created_at, created_by, updated_at, updated_by) VALUES (UUID_TO_BIN(UUID()), 'BILL', "
                            + "'unresolved', 'MONTHLY', TRUE, UTC_TIMESTAMP(6), UUID_TO_BIN(UUID()), UTC_TIMESTAMP(6), "
                            + "UUID_TO_BIN(UUID()))"))
                    .isInstanceOfSatisfying(SQLException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED));
        }
    }

    @Test
    void exposesHealthButDeniesEveryOtherPathWithoutCredentials() throws Exception {
        HttpResponse<String> health = get("/actuator/health");
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"UP\"");
        assertThat(health.headers().firstValue("X-Correlation-Id")).isPresent();

        HttpResponse<String> readiness = get("/actuator/health/readiness");
        assertThat(readiness.statusCode()).isEqualTo(200);

        assertThat(get("/api/anything/v1/resource").statusCode()).isEqualTo(401);
        assertThat(get("/actuator/env").statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> get(String path) throws Exception {
        String port = environment.getRequiredProperty("local.server.port");
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> tablesIn(Connection connection) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (ResultSet rs = connection.getMetaData().getTables(connection.getCatalog(), null, "%", new String[] {"TABLE"})) {
            while (rs.next()) {
                tables.add(rs.getString("TABLE_NAME"));
            }
        }
        return tables;
    }

    private static void assertDenied(Connection connection, String sql) {
        assertThatThrownBy(() -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }).as(sql).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getErrorCode()).as("MySQL error for: " + sql).isEqualTo(ER_TABLEACCESS_DENIED));
    }
}
