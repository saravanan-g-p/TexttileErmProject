package com.saravanan.erp.platform.test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One MySQL 8.4 container per test JVM, with each service schema provisioned from the same template that
 * Docker Compose uses ({@code infra/mysql/provision-service-schema.sql.tpl}).
 *
 * <p>Register it from a service integration test:
 * <pre>{@code
 * @DynamicPropertySource
 * static void database(DynamicPropertyRegistry registry) {
 *     ServiceDatabase.register(registry, "master_data");
 * }
 * }</pre>
 */
public final class ServiceDatabase {

    /** Same image tag as docker-compose.yml. */
    public static final String MYSQL_IMAGE = "mysql:8.4.13";

    private static final String TEMPLATE = "/erp/mysql/provision-service-schema.sql.tpl";
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9_]+");
    private static final Map<String, Credentials> PROVISIONED = new ConcurrentHashMap<>();

    private static volatile MySQLContainer container;

    private ServiceDatabase() {
    }

    /** Provisions {@code schema} once and points the application's datasource and Flyway at it. */
    public static void register(DynamicPropertyRegistry registry, String schema) {
        Credentials credentials = provision(schema);
        registry.add("spring.datasource.url", () -> jdbcUrl(schema));
        registry.add("spring.datasource.username", credentials::runtimeUser);
        registry.add("spring.datasource.password", credentials::runtimePassword);
        registry.add("spring.flyway.url", () -> jdbcUrl(schema));
        registry.add("spring.flyway.user", credentials::migrationUser);
        registry.add("spring.flyway.password", credentials::migrationPassword);
    }

    public static Credentials provision(String schema) {
        return PROVISIONED.computeIfAbsent(schema, ServiceDatabase::createSchema);
    }

    public static Connection connectAsRuntimeUser(String schema) throws SQLException {
        Credentials credentials = provision(schema);
        return DriverManager.getConnection(jdbcUrl(schema), credentials.runtimeUser(), credentials.runtimePassword());
    }

    public static Connection connectAsRoot() throws SQLException {
        MySQLContainer mysql = mysql();
        return DriverManager.getConnection(
                "jdbc:mysql://" + mysql.getHost() + ":" + mysql.getMappedPort(3306) + "/", "root", mysql.getPassword());
    }

    public static String jdbcUrl(String schema) {
        MySQLContainer mysql = mysql();
        return "jdbc:mysql://" + mysql.getHost() + ":" + mysql.getMappedPort(3306) + "/" + schema
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true";
    }

    private static Credentials createSchema(String schema) {
        if (!SAFE.matcher(schema).matches()) {
            throw new IllegalArgumentException("Unsafe schema name: " + schema);
        }
        Credentials credentials = new Credentials(
                schema + "_migrator", "mig_" + schema + "_test_pw",
                schema + "_app", "app_" + schema + "_test_pw");
        String sql = readTemplate()
                .replace("${schema}", schema)
                .replace("${migration_user}", credentials.migrationUser())
                .replace("${migration_password}", credentials.migrationPassword())
                .replace("${runtime_user}", credentials.runtimeUser())
                .replace("${runtime_password}", credentials.runtimePassword());
        try (Connection connection = connectAsRoot(); Statement statement = connection.createStatement()) {
            // Comments may contain semicolons, so drop them before splitting into statements.
            for (String command : stripComments(sql).split(";")) {
                if (!command.isBlank()) {
                    statement.execute(command.strip());
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not provision schema " + schema, e);
        }
        return credentials;
    }

    private static String stripComments(String sql) {
        StringBuilder kept = new StringBuilder();
        for (String line : sql.split("\n")) {
            if (!line.strip().startsWith("--")) {
                kept.append(line).append('\n');
            }
        }
        return kept.toString().strip();
    }

    private static String readTemplate() {
        try (InputStream in = ServiceDatabase.class.getResourceAsStream(TEMPLATE)) {
            if (in == null) {
                throw new IllegalStateException("Missing provisioning template on the classpath: " + TEMPLATE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static MySQLContainer mysql() {
        MySQLContainer current = container;
        if (current == null) {
            synchronized (ServiceDatabase.class) {
                current = container;
                if (current == null) {
                    current = new MySQLContainer(DockerImageName.parse(MYSQL_IMAGE))
                            .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci");
                    current.start();
                    container = current;
                }
            }
        }
        return current;
    }

    public record Credentials(String migrationUser, String migrationPassword, String runtimeUser, String runtimePassword) {
    }
}
