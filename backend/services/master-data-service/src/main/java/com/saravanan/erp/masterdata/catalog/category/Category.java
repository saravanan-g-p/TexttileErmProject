package com.saravanan.erp.masterdata.catalog.category;

import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A node in the product category tree (Phase 3, Section 3.2), at most five levels deep. The default tracking
 * mode is copied to new products only; changing it never changes an existing product.
 */
@Entity
@Table(name = "category")
public class Category extends AuditedEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "parent_id", columnDefinition = "binary(16)")
    private UUID parentId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "default_tracking_mode", nullable = false, columnDefinition = "varchar(10)")
    private TrackingMode defaultTrackingMode;

    @Column(name = "returns_allowed", nullable = false)
    private boolean returnsAllowed;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected Category() {
        // for JPA
    }

    public Category(UUID id, String code, String name, UUID parentId, TrackingMode defaultTrackingMode,
                    boolean returnsAllowed, UUID actor, Instant now) {
        super(id, actor, now);
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.parentId = parentId;
        this.defaultTrackingMode = Objects.requireNonNull(defaultTrackingMode, "defaultTrackingMode");
        this.returnsAllowed = returnsAllowed;
        this.active = true;
    }

    /** Applies an edit. Returns false, leaving the row untouched, when nothing changed. */
    public boolean edit(String newName, UUID newParentId, TrackingMode newMode, boolean newReturnsAllowed, UUID actor, Instant now) {
        if (getId().equals(newParentId)) {
            throw new IllegalArgumentException("A category cannot be its own parent");
        }
        boolean changed = !name.equals(newName) || !Objects.equals(parentId, newParentId)
                || defaultTrackingMode != newMode || returnsAllowed != newReturnsAllowed;
        if (changed) {
            name = Objects.requireNonNull(newName, "name");
            parentId = newParentId;
            defaultTrackingMode = Objects.requireNonNull(newMode, "defaultTrackingMode");
            returnsAllowed = newReturnsAllowed;
            touch(actor, now);
        }
        return changed;
    }

    /** Returns false when it was already in that state. */
    public boolean setActive(boolean newActive, UUID actor, Instant now) {
        if (active == newActive) {
            return false;
        }
        active = newActive;
        touch(actor, now);
        return true;
    }

    /** Business fields for audit rows. */
    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", code);
        fields.put("name", name);
        fields.put("parentId", parentId == null ? null : parentId.toString());
        fields.put("defaultTrackingMode", defaultTrackingMode.name());
        fields.put("returnsAllowed", returnsAllowed);
        fields.put("active", active);
        return fields;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public UUID getParentId() {
        return parentId;
    }

    public TrackingMode getDefaultTrackingMode() {
        return defaultTrackingMode;
    }

    public boolean isReturnsAllowed() {
        return returnsAllowed;
    }

    public boolean isActive() {
        return active;
    }
}
