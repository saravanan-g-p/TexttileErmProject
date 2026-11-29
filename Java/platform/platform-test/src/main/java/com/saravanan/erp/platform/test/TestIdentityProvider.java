package com.saravanan.erp.platform.test;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * A minimal OpenID Connect issuer for integration tests: it serves the discovery document and the JWKS on
 * a loopback port and signs RS256 access tokens. Services validate these tokens through exactly the same
 * code path as production (issuer discovery, JWKS, issuer, audience, expiry and subject checks), so the
 * tests prove the real security configuration rather than a mock.
 *
 * <p>One issuer per test JVM. A second signing key, unknown to the issuer, is available for negative tests.
 */
public final class TestIdentityProvider {

    public static final String AUDIENCE = "erp-api";

    private static volatile TestIdentityProvider instance;

    private final HttpServer server;
    private final String issuer;
    private final RSAKey signingKey;
    private final RSAKey foreignKey;

    private TestIdentityProvider() {
        try {
            signingKey = new RSAKeyGenerator(2048).keyID("test-" + UUID.randomUUID()).keyUse(KeyUse.SIGNATURE).generate();
            foreignKey = new RSAKeyGenerator(2048).keyID("foreign-" + UUID.randomUUID()).generate();
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not create test signing keys", e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/erp-test";
        String jwks = new JWKSet(signingKey.toPublicJWK()).toString();
        String discovery = """
                {"issuer":"%s","jwks_uri":"%s/protocol/openid-connect/certs","id_token_signing_alg_values_supported":["RS256"],\
                "subject_types_supported":["public"],"response_types_supported":["code"]}"""
                .formatted(issuer, issuer);
        server.createContext("/realms/erp-test/.well-known/openid-configuration", exchange -> respond(exchange, discovery));
        server.createContext("/realms/erp-test/protocol/openid-connect/certs", exchange -> respond(exchange, jwks));
        server.start();
    }

    public static TestIdentityProvider get() {
        TestIdentityProvider current = instance;
        if (current == null) {
            synchronized (TestIdentityProvider.class) {
                current = instance;
                if (current == null) {
                    current = new TestIdentityProvider();
                    instance = current;
                }
            }
        }
        return current;
    }

    /** Points the service's resource-server configuration at this issuer. */
    public static void register(DynamicPropertyRegistry registry) {
        TestIdentityProvider provider = get();
        registry.add("erp.security.oidc.issuer-uri", provider::issuer);
        registry.add("erp.security.oidc.audience", () -> AUDIENCE);
    }

    public String issuer() {
        return issuer;
    }

    /** A valid token for {@code subject} carrying the given permission strings. */
    public String token(UUID subject, String... permissions) {
        return sign(signingKey, claims(subject.toString(), AUDIENCE, Instant.now().plus(Duration.ofMinutes(5)), permissions));
    }

    public String expiredToken(UUID subject, String... permissions) {
        return sign(signingKey, claims(subject.toString(), AUDIENCE, Instant.now().minus(Duration.ofMinutes(10)), permissions));
    }

    public String tokenForAudience(UUID subject, String audience, String... permissions) {
        return sign(signingKey, claims(subject.toString(), audience, Instant.now().plus(Duration.ofMinutes(5)), permissions));
    }

    public String tokenWithSubject(String subject, String... permissions) {
        return sign(signingKey, claims(subject, AUDIENCE, Instant.now().plus(Duration.ofMinutes(5)), permissions));
    }

    /** Correct claims, signed by a key the issuer never published. */
    public String tokenSignedByUnknownKey(UUID subject, String... permissions) {
        return sign(foreignKey, claims(subject.toString(), AUDIENCE, Instant.now().plus(Duration.ofMinutes(5)), permissions));
    }

    private JWTClaimsSet claims(String subject, String audience, Instant expiresAt, String... permissions) {
        Instant issuedAt = expiresAt.minus(Duration.ofMinutes(5));
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .audience(audience)
                .issueTime(Date.from(issuedAt))
                .notBeforeTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .jwtID(UUID.randomUUID().toString())
                .claim("permissions", List.of(permissions))
                .claim("name", "Test user")
                .claim("allLocations", true)
                .build();
    }

    /** A token limited to the given locations, as the ERP sign-in issues for branch staff. */
    public String tokenForLocations(UUID subject, List<UUID> locations, String... permissions) {
        JWTClaimsSet base = claims(subject.toString(), AUDIENCE, Instant.now().plus(Duration.ofMinutes(5)), permissions);
        JWTClaimsSet scoped = new JWTClaimsSet.Builder(base)
                .claim("allLocations", false)
                .claim("locations", locations.stream().map(UUID::toString).toList())
                .build();
        return sign(signingKey, scoped);
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign a test token", e);
        }
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
