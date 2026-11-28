package com.saravanan.erp.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Routes real HTTP traffic through the gateway to a stand-in downstream server. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingTest {

    private static final AtomicReference<String> RECEIVED_PATH = new AtomicReference<>();
    private static final AtomicReference<String> RECEIVED_CORRELATION_ID = new AtomicReference<>();
    private static final HttpServer DOWNSTREAM = startDownstream();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Autowired
    private Environment environment;

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) {
        String downstream = "http://localhost:" + DOWNSTREAM.getAddress().getPort();
        registry.add("ERP_MASTER_DATA_URL", () -> downstream);
        registry.add("ERP_PURCHASE_URL", () -> downstream);
        registry.add("ERP_INVENTORY_SALES_URL", () -> downstream);
        registry.add("ERP_FINANCE_REPORTING_URL", () -> downstream);
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
    }

    @BeforeEach
    void reset() {
        RECEIVED_PATH.set(null);
        RECEIVED_CORRELATION_ID.set(null);
    }

    @Test
    void forwardsApiPathsUnchangedWithTheCallersCorrelationId() throws Exception {
        HttpResponse<String> response = get("/api/inventory-sales/v1/stock/balances?location=BR-01", "till-7:42");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("downstream-ok");
        assertThat(RECEIVED_PATH.get()).isEqualTo("/api/inventory-sales/v1/stock/balances?location=BR-01");
        assertThat(RECEIVED_CORRELATION_ID.get()).isEqualTo("till-7:42");
        assertThat(response.headers().allValues("X-Correlation-Id")).containsExactly("till-7:42");
    }

    @Test
    void stampsACorrelationIdWhenTheCallerSendsNone() throws Exception {
        HttpResponse<String> response = get("/api/master-data/v1/locations", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(RECEIVED_CORRELATION_ID.get()).isNotBlank();
        assertThat(response.headers().firstValue("X-Correlation-Id")).contains(RECEIVED_CORRELATION_ID.get());
    }

    @Test
    void deniesPathsOutsideThePublicApiAndNeverForwardsThem() throws Exception {
        assertThat(get("/internal/stock/receipts", null).statusCode()).isEqualTo(401);
        assertThat(get("/api/inventory-sales/stock/receipts", null).statusCode()).isEqualTo(401);
        assertThat(RECEIVED_PATH.get()).isNull();
    }

    @Test
    void passesDownstreamErrorsThroughWithASingleCorrelationId() throws Exception {
        HttpResponse<String> response = get("/api/purchase/v1/denied", "till-7:43");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().allValues("X-Correlation-Id")).containsExactly("till-7:43");
    }

    @Test
    void healthIsPublic() throws Exception {
        assertThat(get("/actuator/health", null).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> get(String path, String correlationId) throws Exception {
        String port = environment.getRequiredProperty("local.server.port");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .GET();
        if (correlationId != null) {
            request.header("X-Correlation-Id", correlationId);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpServer startDownstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                RECEIVED_PATH.set(exchange.getRequestURI().toString());
                RECEIVED_CORRELATION_ID.set(exchange.getRequestHeaders().getFirst("X-Correlation-Id"));
                // Like a real service, echo the id back, so the test proves the client still sees one header.
                exchange.getResponseHeaders().add("X-Correlation-Id", RECEIVED_CORRELATION_ID.get());
                boolean denied = exchange.getRequestURI().getPath().endsWith("/denied");
                byte[] body = (denied ? "" : "downstream-ok").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(denied ? 401 : 200, denied ? -1 : body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
