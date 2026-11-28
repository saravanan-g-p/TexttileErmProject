package com.saravanan.erp.platform.audit;

import com.saravanan.erp.platform.id.UuidBytes;
import com.saravanan.erp.platform.id.UuidV7;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Appends rows to {@code audit_log} inside the caller's transaction. The runtime database user can only
 * insert and read this table (L6), so an audit row, once committed, cannot be changed or removed.
 *
 * <p>Callers must never put card numbers, phone numbers or other personal data in clear text into
 * {@code changedFields} (Phase 3, Section 2).
 */
public class AuditWriter {

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public AuditWriter(JdbcClient jdbc, ObjectMapper json, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(AuditEntry entry) {
        Objects.requireNonNull(entry, "entry");
        UUID id = UuidV7.generate();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Map<String, ?> changes = entry.changedFields();
        jdbc.sql("""
                INSERT INTO audit_log (id, entity_type, entity_id, action, reason_code, remarks, actor_id,
                                       actor_location_id, changed_fields, correlation_id, created_at)
                VALUES (:id, :entityType, :entityId, :action, :reasonCode, :remarks, :actorId,
                        :actorLocationId, CAST(:changedFields AS JSON), :correlationId, :createdAt)
                """)
                .param("id", UuidBytes.toBytes(id))
                .param("entityType", entry.entityType())
                .param("entityId", UuidBytes.toBytes(entry.entityId()))
                .param("action", entry.action())
                .param("reasonCode", entry.reasonCode())
                .param("remarks", entry.remarks())
                .param("actorId", UuidBytes.toBytes(entry.actorId()))
                .param("actorLocationId", entry.actorLocationId() == null ? null : UuidBytes.toBytes(entry.actorLocationId()))
                .param("changedFields", changes == null || changes.isEmpty() ? null : json.writeValueAsString(changes))
                .param("correlationId", entry.correlationId())
                .param("createdAt", Timestamp.from(now))
                .update();
        return id;
    }
}
