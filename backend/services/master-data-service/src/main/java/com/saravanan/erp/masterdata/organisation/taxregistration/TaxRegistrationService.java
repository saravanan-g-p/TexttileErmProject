package com.saravanan.erp.masterdata.organisation.taxregistration;

import com.saravanan.erp.masterdata.organisation.Changes;
import com.saravanan.erp.masterdata.organisation.ConstraintNames;
import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntity;
import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntityRepository;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** [UNRESOLVED-GST] Stores registrations as entered; applies no GST rule. */
@Service
public class TaxRegistrationService {

    public static final String ENTITY_TYPE = "tax_registration";

    public static final String NOT_FOUND = "TAX_REGISTRATION_NOT_FOUND";
    public static final String GSTIN_TAKEN = "GSTIN_TAKEN";
    public static final String LEGAL_ENTITY_NOT_FOUND = "LEGAL_ENTITY_NOT_FOUND";
    public static final String LEGAL_ENTITY_INACTIVE = "LEGAL_ENTITY_INACTIVE";
    public static final String INVALID_PERIOD = "INVALID_PERIOD";

    private final TaxRegistrationRepository registrations;
    private final LegalEntityRepository legalEntities;
    private final AuditWriter audit;
    private final Clock clock;

    public TaxRegistrationService(TaxRegistrationRepository registrations, LegalEntityRepository legalEntities,
                                  AuditWriter audit, Clock clock) {
        this.registrations = registrations;
        this.legalEntities = legalEntities;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<TaxRegistration> list(UUID legalEntityId) {
        return legalEntityId == null
                ? registrations.findAllByOrderByGstinAsc()
                : registrations.findByLegalEntityIdOrderByGstinAsc(legalEntityId);
    }

    @Transactional(readOnly = true)
    public TaxRegistration get(UUID id) {
        return registrations.findById(id).orElseThrow(() -> notFound(id));
    }

    @Transactional
    public TaxRegistration create(UUID legalEntityId, String gstin, String stateCode, String registrationType,
                                  LocalDate effectiveFrom, LocalDate effectiveTo, UUID actor) {
        LegalEntity legalEntity = legalEntities.findForChildCreation(legalEntityId)
                .orElseThrow(() -> ApiException.unprocessable(LEGAL_ENTITY_NOT_FOUND, "No legal entity " + legalEntityId));
        if (!legalEntity.isActive()) {
            throw ApiException.conflict(LEGAL_ENTITY_INACTIVE, "Legal entity " + legalEntity.getCode() + " is inactive");
        }
        if (registrations.existsByGstin(gstin)) {
            throw gstinTaken();
        }
        TaxRegistration registration = new TaxRegistration(UuidV7.generate(), legalEntityId, gstin, stateCode,
                registrationType, effectiveFrom, effectiveTo, actor, clock.instant());
        try {
            registrations.saveAndFlush(registration);
        } catch (DataIntegrityViolationException e) {
            if (ConstraintNames.of(e).filter("uk_tax_registration_gstin"::equals).isPresent()) {
                throw gstinTaken();
            }
            throw e;
        }
        audit.record(AuditEntry.of(ENTITY_TYPE, registration.getId(), "CREATE", actor, registration.snapshot(), CorrelationId.current()));
        return registration;
    }

    @Transactional
    public TaxRegistration update(UUID id, String ifMatch, String registrationType, LocalDate effectiveTo, UUID actor) {
        TaxRegistration registration = get(id);
        EntityTags.check(ifMatch, registration.getVersion());
        if (effectiveTo != null && effectiveTo.isBefore(registration.getEffectiveFrom())) {
            throw ApiException.unprocessable(INVALID_PERIOD, "effectiveTo must not be before effectiveFrom");
        }
        Map<String, Object> before = registration.snapshot();
        if (registration.update(registrationType, effectiveTo, actor, clock.instant())) {
            registrations.flush();
            audit.record(AuditEntry.of(ENTITY_TYPE, id, "UPDATE", actor, Changes.between(before, registration.snapshot()),
                    CorrelationId.current()));
        }
        return registration;
    }

    static ApiException notFound(UUID id) {
        return ApiException.notFound(NOT_FOUND, "No tax registration " + id);
    }

    private static ApiException gstinTaken() {
        return ApiException.conflict(GSTIN_TAKEN, "A tax registration with this GSTIN already exists");
    }
}
