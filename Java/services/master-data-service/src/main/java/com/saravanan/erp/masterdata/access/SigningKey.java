package com.saravanan.erp.masterdata.access;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.text.ParseException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The RSA key that signs ERP access tokens. Read from {@code erp.auth.signing-key-file}; generated and written
 * there on first start, so tokens stay valid across restarts. The private key never leaves that file and is
 * never logged; only the public half is published on the JWKS endpoint.
 */
public final class SigningKey {

    private static final Logger LOG = LoggerFactory.getLogger(SigningKey.class);

    private final RSAKey key;

    private SigningKey(RSAKey key) {
        this.key = key;
    }

    public static SigningKey loadOrCreate(String file) {
        if (file == null || file.isBlank()) {
            throw new IllegalStateException("erp.auth.signing-key-file must be set when erp.auth.issuer is set");
        }
        Path path = Path.of(file);
        try {
            if (Files.exists(path)) {
                RSAKey key = RSAKey.parse(Files.readString(path, StandardCharsets.UTF_8));
                if (!key.isPrivate()) {
                    throw new IllegalStateException("The signing key file holds no private key: " + path);
                }
                return new SigningKey(key);
            }
            RSAKey key = new RSAKeyGenerator(2048).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256)
                    .keyID("erp-" + UUID.randomUUID()).generate();
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.writeString(path, key.toJSONString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            try {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException windows) {
                // NTFS: the file inherits the folder's permissions; keep the config folder private.
            }
            LOG.info("Created a new token signing key at {}", path);
            return new SigningKey(key);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read or write the signing key file " + path, e);
        } catch (ParseException | JOSEException e) {
            throw new IllegalStateException("The signing key file is not a valid RSA JWK: " + path, e);
        }
    }

    public static SigningKey of(RSAKey key) {
        return new SigningKey(key);
    }

    public RSAKey key() {
        return key;
    }

    public String publicJwks() {
        return new JWKSet(key.toPublicJWK()).toString();
    }
}
