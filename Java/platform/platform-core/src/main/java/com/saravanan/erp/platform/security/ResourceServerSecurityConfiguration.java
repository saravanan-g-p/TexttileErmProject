package com.saravanan.erp.platform.security;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Bearer-token security for a service API (Phase 2, Section 5.2), replacing
 * {@link DefaultDenySecurityConfiguration} in services that expose business endpoints.
 *
 * <ul>
 *   <li>Health and build info stay public; {@code /api/**} needs a valid token; everything else is denied.
 *   <li>A token is valid when its signature matches the issuer's JWKS and its issuer, audience, expiry and
 *       subject are acceptable. The subject must be a UUID, because audit columns store it as
 *       {@code BINARY(16)} (Phase 3, Section 1).
 *   <li>Permission strings come from {@link OidcProperties#authoritiesClaim()} and are checked per endpoint
 *       with {@code @PreAuthorize}.
 *   <li>With no issuer configured, a decoder that rejects every token is used, so the APIs answer 401
 *       rather than trusting anything.
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
@EnableConfigurationProperties(OidcProperties.class)
public class ResourceServerSecurityConfiguration {

    @Bean
    SecurityFilterChain resourceServerSecurityFilterChain(HttpSecurity http, OidcProperties properties) throws Exception {
        String[] publicPaths = properties.publicPaths().toArray(String[]::new);
        return http
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        // Service-to-service event delivery; the endpoint checks the shared event token itself.
                        .requestMatchers(HttpMethod.POST, "/internal/events/v1").permitAll()
                        .requestMatchers(publicPaths).permitAll()
                        // The error page the container forwards to after a failure, so a 500 is not reported as 403.
                        // It never includes messages or stack traces (server.error settings).
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(authenticationConverter(properties)))
                        .authenticationEntryPoint(new BearerTokenAuthenticationEntryPoint())
                        .accessDeniedHandler(new BearerTokenAccessDeniedHandler()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Stateless bearer-token API: no cookies or browser sessions, so CSRF tokens do not apply.
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(cache -> cache.disable())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new BearerTokenAuthenticationEntryPoint()))
                .headers(Customizer.withDefaults())
                .build();
    }

    @Bean
    JwtDecoder jwtDecoder(OidcProperties properties) {
        if (!properties.issuerConfigured()) {
            return token -> {
                throw new BadJwtException("No identity provider is configured for this service");
            };
        }
        String issuer = properties.issuerUri().strip();
        OAuth2TokenValidator<Jwt> validator = new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                        audiences -> audiences != null && audiences.contains(properties.audience())),
                ResourceServerSecurityConfiguration::requireUuidSubject);
        // Discovery runs on first use, so a service still starts (and reports health) while the issuer is down.
        return new SupplierJwtDecoder(() -> {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();
            decoder.setJwtValidator(validator);
            return decoder;
        });
    }

    static JwtAuthenticationConverter authenticationConverter(OidcProperties properties) {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(properties.authoritiesClaim());
        authorities.setAuthorityPrefix("");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    static OAuth2TokenValidatorResult requireUuidSubject(Jwt jwt) {
        String subject = jwt.getSubject();
        try {
            if (subject != null && UUID.fromString(subject).toString().equals(subject.toLowerCase(Locale.ROOT))) {
                return OAuth2TokenValidatorResult.success();
            }
        } catch (IllegalArgumentException ignored) {
            // falls through to the failure below
        }
        return OAuth2TokenValidatorResult.failure(
                new OAuth2Error("invalid_token", "The token subject must be a UUID", null));
    }
}
