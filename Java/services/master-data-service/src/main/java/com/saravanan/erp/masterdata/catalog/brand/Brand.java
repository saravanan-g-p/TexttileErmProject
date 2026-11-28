package com.saravanan.erp.masterdata.catalog.brand;

import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** A brand, including the store's own labels (Phase 3, Section 3.2). */
@Entity
@Table(name = "brand")
public class Brand extends AuditedEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "is_own_label", nullable = false)
    private boolean ownLabel;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected Brand() {
        // for JPA
    }

    public Brand(UUID id, String code, String name, boolean ownLabel, UUID actor, Instant now) {
        super(id, actor, now);
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.ownLabel = ownLabel;
        this.active = true;
    }

    /** Returns false, leaving the row untouched, when nothing changed. */
    public boolean edit(String newName, boolean newOwnLabel, UUID actor, Instant now) {
        boolean changed = !name.equals(newName) || ownLabel != newOwnLabel;
        if (changed) {
            name = Objects.requireNonNull(newName, "name");
            ownLabel = newOwnLabel;
            touch(actor, now);
        }
        return changed;
    }

    public boolean setActive(boolean newActive, UUID actor, Instant now) {
        if (active == newActive) {
            return false;
        }
        active = newActive;
        touch(actor, now);
        return true;
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", code);
        fields.put("name", name);
        fields.put("ownLabel", ownLabel);
        fields.put("active", active);
        return fields;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public boolean isOwnLabel() {
        return ownLabel;
    }

    public boolean isActive() {
        return active;
    }
}
