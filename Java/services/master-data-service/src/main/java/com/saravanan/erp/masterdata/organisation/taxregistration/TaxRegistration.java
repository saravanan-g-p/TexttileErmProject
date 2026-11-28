package com.saravanan.erp.masterdata.organisation.taxregistration;

import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * [UNRESOLVED-GST] One GST registration of a legal entity (Phase 3, Section 3.1). The table works whether
 * B1 is answered as one GSTIN for the company or one per state. No GST rule is applied here: the GSTIN is
 * checked for length and characters only, and the registration type has no value list.
 */
@Entity
@Table(name = "tax_registration")
public class TaxRegistration extends AuditedEntity {

    @Column(name = "legal_entity_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID legalEntityId;

    @Column(name = "gstin", nullable = false, updatable = false, length = 15)
    private String gstin;

    @Column(name = "state_code", nullable = false, updatable = false, columnDefinition = "char(2)")
    private String stateCode;

    @Column(name = "registration_type", length = 30)
    private String registrationType;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    protected TaxRegistration() {
        // for JPA
    }

    public TaxRegistration(UUID id, UUID legalEntityId, String gstin, String stateCode, String registrationType,
                           LocalDate effectiveFrom, LocalDate effectiveTo, UUID actor, Instant now) {
        super(id, actor, now);
        this.legalEntityId = Objects.requireNonNull(legalEntityId, "legalEntityId");
        this.gstin = Objects.requireNonNull(gstin, "gstin");
        this.stateCode = Objects.requireNonNull(stateCode, "stateCode");
        this.registrationType = registrationType;
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.effectiveTo = effectiveTo;
    }

    /** Returns false, and leaves the row untouched, when nothing changed. */
    public boolean update(String newRegistrationType, LocalDate newEffectiveTo, UUID actor, Instant now) {
        if (Objects.equals(registrationType, newRegistrationType) && Objects.equals(effectiveTo, newEffectiveTo)) {
            return false;
        }
        this.registrationType = newRegistrationType;
        this.effectiveTo = newEffectiveTo;
        touch(actor, now);
        return true;
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("legalEntityId", legalEntityId.toString());
        fields.put("gstin", gstin);
        fields.put("stateCode", stateCode);
        fields.put("registrationType", registrationType);
        fields.put("effectiveFrom", effectiveFrom.toString());
        fields.put("effectiveTo", effectiveTo == null ? null : effectiveTo.toString());
        return fields;
    }

    public UUID getLegalEntityId() {
        return legalEntityId;
    }

    public String getGstin() {
        return gstin;
    }

    public String getStateCode() {
        return stateCode;
    }

    public String getRegistrationType() {
        return registrationType;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public LocalDate getEffectiveTo() {
        return effectiveTo;
    }
}
