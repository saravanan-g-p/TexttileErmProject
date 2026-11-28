package com.saravanan.erp.platform.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Columns every mutable row carries (Phase 3, Section 1): an application-generated UUIDv7 key, who created
 * and last changed it and when, and the JPA version used for optimistic locking.
 *
 * <p>Timestamps are truncated to microseconds to match {@code DATETIME(6)}, so a value read back equals
 * the value written.
 */
@MappedSuperclass
public abstract class AuditedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID id;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, columnDefinition = "binary(16)")
    private UUID updatedBy;

    /** Null until the row is first persisted, which is how Spring Data tells a new row from a stored one. */
    @Version
    @Column(name = "version", nullable = false)
    private Integer version;

    protected AuditedEntity() {
        // for JPA
    }

    protected AuditedEntity(UUID id, UUID actor, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        Instant at = truncate(now);
        this.createdAt = at;
        this.createdBy = Objects.requireNonNull(actor, "actor");
        this.updatedAt = at;
        this.updatedBy = actor;
    }

    /** Records who changed the row. The version is incremented by JPA when the row is flushed. */
    protected void touch(UUID actor, Instant now) {
        this.updatedAt = truncate(now);
        this.updatedBy = Objects.requireNonNull(actor, "actor");
    }

    public UUID getId() {
        return id;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    /** The row version, also the HTTP ETag. 0 for a row that has not been flushed yet. */
    public int getVersion() {
        return version == null ? 0 : version;
    }

    private static Instant truncate(Instant instant) {
        return Objects.requireNonNull(instant, "now").truncatedTo(ChronoUnit.MICROS);
    }

    @Override
    public final boolean equals(Object other) {
        return this == other
                || (other instanceof AuditedEntity entity && getClass() == entity.getClass() && id.equals(entity.id));
    }

    @Override
    public final int hashCode() {
        return id.hashCode();
    }
}
