package com.saravanan.erp.masterdata.access;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Built-in sign-in ({@code erp.auth.*}, ADR 0004).
 *
 * @param issuer the token issuer URL every service trusts, for example {@code http://localhost:8081/auth};
 *     the other services set {@code ERP_OIDC_ISSUER_URI} to the same value
 * @param signingKeyFile where the RSA signing key is kept (JWK JSON). Created on first start when missing;
 *     keep it outside the repository, next to the external config files.
 * @param tokenTtl how long an access token is valid; one shop day by default
 * @param bootstrapAdminPassword when no user exists yet, an {@code admin} user is created with this password
 *     and must change it at first sign-in. Leave empty after the first start.
 * @param maxFailedAttempts failed sign-ins before the account is locked
 * @param lockout how long a locked account stays locked
 */
@ConfigurationProperties("erp.auth")
public record AuthProperties(
        String issuer,
        String signingKeyFile,
        @DefaultValue("12h") Duration tokenTtl,
        String bootstrapAdminPassword,
        @DefaultValue("5") int maxFailedAttempts,
        @DefaultValue("15m") Duration lockout) {

    public boolean enabled() {
        return issuer != null && !issuer.isBlank();
    }
}
