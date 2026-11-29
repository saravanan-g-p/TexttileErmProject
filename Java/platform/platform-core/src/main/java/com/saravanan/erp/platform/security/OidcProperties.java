package com.saravanan.erp.platform.security;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Token validation settings for a service acting as an OAuth2 resource server (Phase 2, Section 5.2).
 *
 * <p>The provider is any OpenID Connect issuer: decision A5 (which provider) is still open, so nothing here
 * is specific to one product. Without an issuer every API call is rejected with 401.
 *
 * @param issuerUri issuer URL; its {@code /.well-known/openid-configuration} must name the JWKS. Empty means
 *     no identity provider is configured.
 * @param audience required {@code aud} value (Phase 2: {@code erp-api}).
 * @param authoritiesClaim token claim that lists the caller's permission strings, such as
 *     {@code org.location.manage}. The ERP sign-in service puts each user's role permissions here.
 * @param publicPaths extra paths that need no token, such as the sign-in endpoint of the service that issues
 *     tokens. Empty for every other service.
 */
@ConfigurationProperties("erp.security.oidc")
public record OidcProperties(
        String issuerUri,
        @DefaultValue("erp-api") String audience,
        @DefaultValue("permissions") String authoritiesClaim,
        @DefaultValue List<String> publicPaths) {

    public boolean issuerConfigured() {
        return issuerUri != null && !issuerUri.isBlank();
    }
}
