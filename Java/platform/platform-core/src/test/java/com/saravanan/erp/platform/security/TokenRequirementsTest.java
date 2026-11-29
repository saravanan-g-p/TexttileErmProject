package com.saravanan.erp.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The token requirements documented in ADR 0002, decision 5: the subject must be a canonical UUID, and
 * permissions are read from one top-level claim, as an array or a space-separated string, with no prefix.
 */
class TokenRequirementsTest {

    private static final OidcProperties DEFAULTS = new OidcProperties("http://issuer.example", "erp-api", "permissions", java.util.List.of());

    @Test
    void acceptsCanonicalUuidSubjectInEitherCase() {
        assertThat(subjectAccepted("0190f3a2-7b1c-7d4e-8f00-1234567890ab")).isTrue();
        assertThat(subjectAccepted("0190F3A2-7B1C-7D4E-8F00-1234567890AB")).isTrue();
    }

    @Test
    void refusesNonUuidOrNonCanonicalSubjects() {
        assertThat(subjectAccepted("auth0|5f7c8ec7c33c6c004bbafe82")).isFalse();
        assertThat(subjectAccepted("0190f3a27b1c7d4e8f001234567890ab")).isFalse();
        assertThat(subjectAccepted("1-2-3-4-5")).isFalse();
        assertThat(subjectAccepted("")).isFalse();
    }

    @Test
    void readsPermissionsFromAnArrayWithoutPrefix() {
        assertThat(authorities(DEFAULTS, b -> b.claim("permissions", List.of("org.location.manage", "org.legal-entity.manage"))))
                .containsExactlyInAnyOrder("org.location.manage", "org.legal-entity.manage");
    }

    @Test
    void readsPermissionsFromASpaceSeparatedString() {
        assertThat(authorities(DEFAULTS, b -> b.claim("permissions", "org.location.manage org.tax-registration.manage")))
                .containsExactlyInAnyOrder("org.location.manage", "org.tax-registration.manage");
    }

    @Test
    void missingClaimGivesNoPermissions() {
        assertThat(authorities(DEFAULTS, b -> b.claim("scope", "org.location.manage"))).isEmpty();
    }

    @Test
    void nestedClaimsAreNotRead() {
        assertThat(authorities(DEFAULTS,
                b -> b.claim("realm_access", Map.of("roles", List.of("org.location.manage"))))).isEmpty();
    }

    @Test
    void claimNameIsConfigurable() {
        OidcProperties custom = new OidcProperties("http://issuer.example", "erp-api", "erp_permissions", java.util.List.of());
        assertThat(authorities(custom, b -> b
                .claim("erp_permissions", List.of("org.location.manage"))
                .claim("permissions", List.of("org.legal-entity.manage"))))
                .containsExactly("org.location.manage");
    }

    private static boolean subjectAccepted(String subject) {
        Jwt jwt = jwt(b -> b.subject(subject));
        return !ResourceServerSecurityConfiguration.requireUuidSubject(jwt).hasErrors();
    }

    private static List<String> authorities(OidcProperties properties, Consumer<Jwt.Builder> claims) {
        Jwt jwt = jwt(b -> {
            b.subject("0190f3a2-7b1c-7d4e-8f00-1234567890ab");
            claims.accept(b);
        });
        return ResourceServerSecurityConfiguration.authenticationConverter(properties).convert(jwt).getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                // Spring Security 7 adds FACTOR_BEARER to every bearer token; it is not read from the token.
                .filter(authority -> !authority.startsWith("FACTOR_"))
                .toList();
    }

    private static Jwt jwt(Consumer<Jwt.Builder> customiser) {
        Instant now = Instant.now();
        Jwt.Builder builder = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300));
        customiser.accept(builder);
        return builder.build();
    }
}
