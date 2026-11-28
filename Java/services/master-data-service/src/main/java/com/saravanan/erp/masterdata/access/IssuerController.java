package com.saravanan.erp.masterdata.access;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public half of the built-in issuer: OIDC discovery and the JWKS (public key only). Services find the
 * key through discovery exactly as they would with an external identity provider.
 */
@RestController
public class IssuerController {

    private final AuthProperties properties;
    private final ObjectProvider<SigningKey> signingKey;

    public IssuerController(AuthProperties properties, ObjectProvider<SigningKey> signingKey) {
        this.properties = properties;
        this.signingKey = signingKey;
    }

    @GetMapping(path = "/auth/.well-known/openid-configuration", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> discovery() {
        if (!properties.enabled()) {
            return ResponseEntity.notFound().build();
        }
        String issuer = properties.issuer().strip();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("issuer", issuer);
        body.put("jwks_uri", issuer + "/jwks");
        body.put("id_token_signing_alg_values_supported", List.of("RS256"));
        body.put("subject_types_supported", List.of("public"));
        body.put("response_types_supported", List.of("token"));
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(body);
    }

    @GetMapping(path = "/auth/jwks", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> jwks() {
        SigningKey key = signingKey.getIfAvailable();
        if (key == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(key.publicJwks());
    }
}
