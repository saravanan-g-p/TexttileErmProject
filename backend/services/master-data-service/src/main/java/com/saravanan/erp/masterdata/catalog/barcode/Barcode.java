package com.saravanan.erp.masterdata.catalog.barcode;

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
 * A scannable code for one variant. A code is never reused, even after deactivation (Phase 3, Section 3.2),
 * and a deactivated code is never reactivated: the row stays so the code stays taken.
 */
@Entity
@Table(name = "barcode")
public class Barcode extends AuditedEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "variant_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID variantId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "barcode_type", nullable = false, updatable = false, columnDefinition = "varchar(10)")
    private BarcodeType barcodeType;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected Barcode() {
        // for JPA
    }

    public Barcode(UUID id, String code, UUID variantId, BarcodeType barcodeType, UUID actor, Instant now) {
        super(id, actor, now);
        this.code = Objects.requireNonNull(code, "code");
        this.variantId = Objects.requireNonNull(variantId, "variantId");
        this.barcodeType = Objects.requireNonNull(barcodeType, "barcodeType");
        this.active = true;
    }

    /** One-way. Returns false when it was already inactive. */
    public boolean deactivate(UUID actor, Instant now) {
        if (!active) {
            return false;
        }
        active = false;
        touch(actor, now);
        return true;
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", code);
        fields.put("variantId", variantId.toString());
        fields.put("barcodeType", barcodeType.name());
        fields.put("active", active);
        return fields;
    }

    public String getCode() {
        return code;
    }

    public UUID getVariantId() {
        return variantId;
    }

    public BarcodeType getBarcodeType() {
        return barcodeType;
    }

    public boolean isActive() {
        return active;
    }
}
