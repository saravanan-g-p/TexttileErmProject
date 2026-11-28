package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.platform.security.CurrentActor;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Signs RS256 access tokens in the shape every service's resource-server configuration expects: a UUID
 * subject, the {@code erp-api} audience, the role permissions in {@code permissions} and the location scope
 * in {@code locations} / {@code allLocations}. Permission changes apply at the user's next sign-in.
 */
@Service
public class TokenService {

    private final JwtEncoder encoder;
    private final AuthProperties properties;
    private final Clock clock;
    private final String audience;

    public TokenService(JwtEncoder encoder, AuthProperties properties, Clock clock,
                        @Value("${erp.security.oidc.audience:erp-api}") String audience) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
        this.audience = audience;
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }

    public IssuedToken issue(UUID userId, String username, String displayName, Set<String> permissions,
                             boolean allLocations, List<UUID> locations) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expires = now.plus(properties.tokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.issuer().strip())
                .subject(userId.toString())
                .audience(List.of(audience))
                .issuedAt(now)
                .notBefore(now)
                .expiresAt(expires)
                .id(UUID.randomUUID().toString())
                .claim("preferred_username", username)
                .claim(CurrentActor.NAME_CLAIM, displayName)
                .claim("permissions", List.copyOf(permissions))
                .claim(CurrentActor.ALL_LOCATIONS_CLAIM, allLocations)
                .claim(CurrentActor.LOCATIONS_CLAIM, locations.stream().map(UUID::toString).toList())
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return new IssuedToken(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), expires);
    }
}
