package com.saravanan.erp.masterdata.organisation.legalentity;

import com.saravanan.erp.masterdata.organisation.Changes;
import com.saravanan.erp.masterdata.organisation.ConstraintNames;
import com.saravanan.erp.masterdata.organisation.location.LocationRepository;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import java.time.Clock;
import java.time.Month;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LegalEntityService {

    public static final String ENTITY_TYPE = "legal_entity";

    public static final String NOT_FOUND = "LEGAL_ENTITY_NOT_FOUND";
    public static final String CODE_TAKEN = "CODE_TAKEN";
    public static final String PAN_TAKEN = "PAN_TAKEN";
    public static final String HAS_ACTIVE_LOCATIONS = "HAS_ACTIVE_LOCATIONS";

    private final LegalEntityRepository legalEntities;
    private final LocationRepository locations;
    private final AuditWriter audit;
    private final Clock clock;

    public LegalEntityService(LegalEntityRepository legalEntities, LocationRepository locations, AuditWriter audit, Clock clock) {
        this.legalEntities = legalEntities;
        this.locations = locations;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<LegalEntity> list(Boolean active) {
        return active == null ? legalEntities.findAllByOrderByCodeAsc() : legalEntities.findByActiveOrderByCodeAsc(active);
    }

    @Transactional(readOnly = true)
    public LegalEntity get(UUID id) {
        return legalEntities.findById(id).orElseThrow(() -> notFound(id));
    }

    @Transactional
    public LegalEntity create(String code, String legalName, String pan, int fyStartMonth, UUID actor) {
        if (legalEntities.existsByCode(code)) {
            throw codeTaken(code);
        }
        if (legalEntities.existsByPan(pan)) {
            throw panTaken();
        }
        LegalEntity entity = new LegalEntity(UuidV7.generate(), code, legalName.strip(), pan, Month.of(fyStartMonth), actor, clock.instant());
        try {
            legalEntities.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent create of the same code or PAN.
            throw ConstraintNames.of(e)
                    .map(name -> switch (name) {
                        case "uk_legal_entity_code" -> codeTaken(code);
                        case "uk_legal_entity_pan" -> panTaken();
                        default -> null;
                    })
                    .map(RuntimeException.class::cast)
                    .orElse(e);
        }
        audit.record(AuditEntry.of(ENTITY_TYPE, entity.getId(), "CREATE", actor, entity.snapshot(), CorrelationId.current()));
        return entity;
    }

    @Transactional
    public LegalEntity rename(UUID id, String ifMatch, String legalName, UUID actor) {
        LegalEntity entity = get(id);
        EntityTags.check(ifMatch, entity.getVersion());
        Map<String, Object> before = entity.snapshot();
        String newName = legalName.strip();
        if (!newName.equals(entity.getLegalName())) {
            entity.rename(newName, actor, clock.instant());
            legalEntities.flush();
            audit.record(AuditEntry.of(ENTITY_TYPE, id, "UPDATE", actor, Changes.between(before, entity.snapshot()), CorrelationId.current()));
        }
        return entity;
    }

    /**
     * Deactivates the entity. Refused while it has active locations, because every location must belong to
     * an active entity. The exclusive row lock makes this check safe against a concurrent location create.
     */
    @Transactional
    public LegalEntity deactivate(UUID id, String ifMatch, UUID actor) {
        LegalEntity entity = legalEntities.findForStatusChange(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, entity.getVersion());
        if (!entity.isActive()) {
            return entity;
        }
        if (locations.existsByLegalEntityIdAndActiveTrue(id)) {
            throw ApiException.conflict(HAS_ACTIVE_LOCATIONS, "Deactivate this legal entity's locations first");
        }
        return changeStatus(entity, false, "DEACTIVATE", actor);
    }

    @Transactional
    public LegalEntity activate(UUID id, String ifMatch, UUID actor) {
        LegalEntity entity = legalEntities.findForStatusChange(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, entity.getVersion());
        return entity.isActive() ? entity : changeStatus(entity, true, "ACTIVATE", actor);
    }

    private LegalEntity changeStatus(LegalEntity entity, boolean active, String action, UUID actor) {
        Map<String, Object> before = entity.snapshot();
        entity.setActive(active, actor, clock.instant());
        legalEntities.flush();
        audit.record(AuditEntry.of(ENTITY_TYPE, entity.getId(), action, actor, Changes.between(before, entity.snapshot()), CorrelationId.current()));
        return entity;
    }

    static ApiException notFound(UUID id) {
        return ApiException.notFound(NOT_FOUND, "No legal entity " + id);
    }

    private static ApiException codeTaken(String code) {
        return ApiException.conflict(CODE_TAKEN, "A legal entity with code " + code + " already exists");
    }

    private static ApiException panTaken() {
        return ApiException.conflict(PAN_TAKEN, "A legal entity with this PAN already exists");
    }
}
