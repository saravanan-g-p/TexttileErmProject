package com.saravanan.erp.platform.idempotency;

import com.saravanan.erp.platform.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code Idempotency-Key} handling for unsafe calls such as bill finalize, GRN post, dispatch and receipt
 * (Phase 3, Section 2). The key row is inserted in the same transaction as the business change, so a
 * concurrent retry with the same key waits on the row lock and then gets the stored response instead of
 * applying the change twice. Reusing a key for a different request body is refused. Rows live 30 days.
 */
public class IdempotencyService {

    public static final String HEADER = "Idempotency-Key";
    public static final String KEY_REQUIRED = "IDEMPOTENCY_KEY_REQUIRED";
    public static final String KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,64}");
    private static final Duration RETENTION = Duration.ofDays(30);

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public IdempotencyService(JdbcClient jdbc, ObjectMapper json, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Runs {@code action} once per key. A repeat with the same key and body returns the first response.
     *
     * @param scope the operation, for example {@code bill.finalize}; keys are unique per scope
     * @param key the client's {@code Idempotency-Key} header
     * @param request what identifies the request: path ids plus body
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T execute(String scope, String key, Object request, Class<T> responseType, Supplier<T> action) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, KEY_REQUIRED,
                    "Send an Idempotency-Key header of 8 to 64 letters, digits or . _ : -");
        }
        String storedKey = scope + ":" + key;
        if (storedKey.length() > 100) {
            throw new IllegalArgumentException("Scope too long for idempotency keys: " + scope);
        }
        byte[] hash = sha256(scope + "\n" + json.writeValueAsString(request));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        try {
            jdbc.sql("""
                    INSERT INTO idempotency_request (idempotency_key, request_hash, created_at, expires_at)
                    VALUES (:key, :hash, :now, :expires)
                    """)
                    .param("key", storedKey).param("hash", hash)
                    .param("now", Timestamp.from(now)).param("expires", Timestamp.from(now.plus(RETENTION)))
                    .update();
        } catch (DuplicateKeyException repeat) {
            record Stored(byte[] hash, String body) {
            }
            Stored stored = jdbc.sql("SELECT request_hash, CAST(response_body AS CHAR) FROM idempotency_request WHERE idempotency_key = :key")
                    .param("key", storedKey)
                    .query((rs, n) -> new Stored(rs.getBytes(1), rs.getString(2)))
                    .single();
            if (!Arrays.equals(stored.hash(), hash)) {
                throw ApiException.unprocessable(KEY_REUSED, "This Idempotency-Key was already used for a different request");
            }
            if (stored.body() == null) {
                throw ApiException.conflict(KEY_REUSED, "The first request with this Idempotency-Key did not complete");
            }
            return json.readValue(stored.body(), responseType);
        }
        T response = action.get();
        jdbc.sql("UPDATE idempotency_request SET response_status = 200, response_body = CAST(:body AS JSON) WHERE idempotency_key = :key")
                .param("body", json.writeValueAsString(response)).param("key", storedKey).update();
        return response;
    }

    /** Deletes expired rows. Returns the number deleted. */
    public int purgeExpired() {
        return jdbc.sql("DELETE FROM idempotency_request WHERE expires_at < :now LIMIT 5000")
                .param("now", Timestamp.from(clock.instant())).update();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
