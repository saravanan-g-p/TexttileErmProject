package com.saravanan.erp.masterdata.access;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
class AccessConfiguration {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SigningKey signingKey(AuthProperties properties) {
        if (!properties.enabled()) {
            return null;
        }
        return SigningKey.loadOrCreate(properties.signingKeyFile());
    }

    @Bean
    JwtEncoder jwtEncoder(org.springframework.beans.factory.ObjectProvider<SigningKey> signingKey) {
        SigningKey key = signingKey.getIfAvailable();
        if (key == null) {
            return parameters -> {
                throw new IllegalStateException("Sign-in is not configured: set erp.auth.issuer");
            };
        }
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key.key())));
    }
}
