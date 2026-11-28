package com.saravanan.erp.masterdata.organisation.legalentity;

import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.Month;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The company that owns the books (Phase 3, Section 3.1). Code, PAN, base currency and financial-year start
 * are fixed at creation: documents, numbering periods and other services' read models depend on them.
 */
@Entity
@Table(name = "legal_entity")
public class LegalEntity extends AuditedEntity {

    /** Release 1 books are kept in INR only; the column has a CHECK constraint to match. */
    public static final String BASE_CURRENCY = "INR";

    @Column(name = "code", nullable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "legal_name", nullable = false, length = 200)
    private String legalName;

    @Column(name = "pan", nullable = false, updatable = false, columnDefinition = "char(10)")
    private String pan;

    @Column(name = "base_currency", nullable = false, updatable = false, columnDefinition = "char(3)")
    private String baseCurrency;

    @Column(name = "fy_start_month", nullable = false, updatable = false, columnDefinition = "tinyint")
    private int fyStartMonth;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected LegalEntity() {
        // for JPA
    }

    public LegalEntity(UUID id, String code, String legalName, String pan, Month fyStartMonth, UUID actor, Instant now) {
        super(id, actor, now);
        this.code = Objects.requireNonNull(code, "code");
        this.legalName = Objects.requireNonNull(legalName, "legalName");
        this.pan = Objects.requireNonNull(pan, "pan");
        this.baseCurrency = BASE_CURRENCY;
        this.fyStartMonth = Objects.requireNonNull(fyStartMonth, "fyStartMonth").getValue();
        this.active = true;
    }

    public void rename(String newLegalName, UUID actor, Instant now) {
        this.legalName = Objects.requireNonNull(newLegalName, "legalName");
        touch(actor, now);
    }

    public void setActive(boolean newActive, UUID actor, Instant now) {
        this.active = newActive;
        touch(actor, now);
    }

    /** Business fields for audit rows. */
    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", code);
        fields.put("legalName", legalName);
        fields.put("pan", pan);
        fields.put("baseCurrency", baseCurrency);
        fields.put("fyStartMonth", fyStartMonth);
        fields.put("active", active);
        return fields;
    }

    public String getCode() {
        return code;
    }

    public String getLegalName() {
        return legalName;
    }

    public String getPan() {
        return pan;
    }

    public String getBaseCurrency() {
        return baseCurrency;
    }

    public int getFyStartMonth() {
        return fyStartMonth;
    }

    public boolean isActive() {
        return active;
    }
}
