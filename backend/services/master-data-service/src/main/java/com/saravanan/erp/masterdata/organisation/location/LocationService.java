package com.saravanan.erp.masterdata.organisation.location;

import com.saravanan.erp.masterdata.organisation.Changes;
import com.saravanan.erp.masterdata.organisation.ConstraintNames;
import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntity;
import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntityRepository;
import com.saravanan.erp.masterdata.organisation.taxregistration.TaxRegistration;
import com.saravanan.erp.masterdata.organisation.taxregistration.TaxRegistrationRepository;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Locations and their sub-locations (Phase 3, Section 3.1, H5).
 *
 * <p>Every change runs in one transaction that also writes one audit row and one
 * {@code org.location.changed.v1} outbox event per location row it touched, so other services see a site
 * and its sub-locations change together or not at all.
 */
@Service
public class LocationService {

    public static final String ENTITY_TYPE = "location";

    public static final String NOT_FOUND = "LOCATION_NOT_FOUND";
    public static final String CODE_TAKEN = "CODE_TAKEN";
    public static final String TYPE_NOT_CREATABLE = "LOCATION_TYPE_NOT_CREATABLE";
    public static final String SUB_LOCATION_READ_ONLY = "SUB_LOCATION_READ_ONLY";
    public static final String STOCK_HOLDING_CANNOT_BE_REMOVED = "STOCK_HOLDING_CANNOT_BE_REMOVED";
    public static final String LEGAL_ENTITY_NOT_FOUND = "LEGAL_ENTITY_NOT_FOUND";
    public static final String LEGAL_ENTITY_INACTIVE = "LEGAL_ENTITY_INACTIVE";
    public static final String TAX_REGISTRATION_NOT_FOUND = "TAX_REGISTRATION_NOT_FOUND";
    public static final String TAX_REGISTRATION_ENTITY_MISMATCH = "TAX_REGISTRATION_ENTITY_MISMATCH";

    private final LocationRepository locations;
    private final LegalEntityRepository legalEntities;
    private final TaxRegistrationRepository taxRegistrations;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public LocationService(LocationRepository locations, LegalEntityRepository legalEntities,
                           TaxRegistrationRepository taxRegistrations, AuditWriter audit, OutboxWriter outbox, Clock clock) {
        this.locations = locations;
        this.legalEntities = legalEntities;
        this.taxRegistrations = taxRegistrations;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    /** A site with its sub-locations, or a sub-location on its own (then {@code subLocations} is empty). */
    public record LocationTree(Location location, List<Location> subLocations) {
    }

    public record SiteDetails(String name, LocationType type, UUID legalEntityId, UUID taxRegistrationId,
                              String stateCode, Address address, boolean stockHolding) {
    }

    public record LocationFilter(LocationType type, Boolean active, UUID legalEntityId, UUID parentId, String query) {
    }

    @Transactional(readOnly = true)
    public Page<Location> search(LocationFilter filter, int page, int size) {
        Specification<Location> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (filter.type() != null) {
                predicates.add(cb.equal(root.get("locationType"), filter.type()));
            }
            if (filter.active() != null) {
                predicates.add(cb.equal(root.get("active"), filter.active()));
            }
            if (filter.legalEntityId() != null) {
                predicates.add(cb.equal(root.get("legalEntityId"), filter.legalEntityId()));
            }
            if (filter.parentId() != null) {
                predicates.add(cb.equal(root.get("parentLocationId"), filter.parentId()));
            }
            if (filter.query() != null && !filter.query().isBlank()) {
                String prefix = escapeLike(filter.query().strip());
                predicates.add(cb.or(
                        cb.like(root.get("code"), prefix.toUpperCase(Locale.ROOT) + "%", '\\'),
                        cb.like(root.get("name"), prefix + "%", '\\')));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return locations.findAll(specification, PageRequest.of(page, size, Sort.by("code")));
    }

    @Transactional(readOnly = true)
    public LocationTree get(UUID id) {
        Location location = find(id);
        return new LocationTree(location, location.isSite() ? locations.findByParentLocationIdOrderByCodeAsc(id) : List.of());
    }

    /**
     * Creates a site and, when it holds stock, its QUARANTINE, DAMAGED and IN_TRANSIT sub-locations (H5).
     * The legal entity is read under a shared lock, so it cannot be deactivated while this runs.
     */
    @Transactional
    public LocationTree create(String code, SiteDetails details, UUID actor) {
        if (!details.type().isSite()) {
            throw ApiException.unprocessable(TYPE_NOT_CREATABLE,
                    details.type() + " locations are created with their site and cannot be created directly");
        }
        LegalEntity legalEntity = legalEntities.findForChildCreation(details.legalEntityId())
                .orElseThrow(() -> ApiException.unprocessable(LEGAL_ENTITY_NOT_FOUND, "No legal entity " + details.legalEntityId()));
        requireActive(legalEntity);
        requireRegistrationOf(details.taxRegistrationId(), legalEntity);

        Instant now = clock.instant();
        Location site = Location.site(UuidV7.generate(), code, details.name().strip(), details.type(), legalEntity.getId(),
                details.taxRegistrationId(), details.stateCode(), details.address().normalised(), details.stockHolding(), actor, now);
        List<Location> subLocations = details.stockHolding() ? newSubLocations(site, actor, now) : List.of();

        List<Location> rows = new ArrayList<>();
        rows.add(site);
        rows.addAll(subLocations);
        requireCodesFree(rows);
        saveNew(rows);
        for (Location row : rows) {
            recordChange(row, "CREATE", row.snapshot(), actor);
        }
        return new LocationTree(site, byCode(subLocations));
    }

    /**
     * Edits a site. Its sub-locations follow its tax registration, state code and name in the same
     * transaction. Stock holding can be turned on (the sub-locations are created then) but never off: this
     * service cannot see stock (A7), so turning it off could hide stock that still exists.
     */
    @Transactional
    public LocationTree update(UUID id, String ifMatch, SiteDetails details, UUID actor) {
        Location site = find(id);
        requireSite(site);
        EntityTags.check(ifMatch, site.getVersion());
        if (site.isStockHolding() && !details.stockHolding()) {
            throw ApiException.conflict(STOCK_HOLDING_CANNOT_BE_REMOVED,
                    "A stock-holding location cannot stop holding stock. Deactivate it instead");
        }
        LegalEntity legalEntity = legalEntities.findById(site.getLegalEntityId()).orElseThrow();
        requireRegistrationOf(details.taxRegistrationId(), legalEntity);

        Instant now = clock.instant();
        List<Location> existingSubs = locations.findByParentLocationIdOrderByCodeAsc(id);
        Map<Location, Map<String, Object>> before = snapshots(site, existingSubs);
        boolean addsStockHolding = !site.isStockHolding() && details.stockHolding();

        site.editSite(details.name().strip(), details.address().normalised(), details.stateCode(),
                details.taxRegistrationId(), details.stockHolding(), actor, now);
        for (Location sub : existingSubs) {
            sub.followSite(site, actor, now);
        }
        List<Location> createdSubs = addsStockHolding && existingSubs.isEmpty() ? newSubLocations(site, actor, now) : List.of();
        if (!createdSubs.isEmpty()) {
            requireCodesFree(createdSubs);
            saveNew(createdSubs);
        }
        locations.flush();

        recordChanges(before, actor, "UPDATE");
        for (Location sub : createdSubs) {
            recordChange(sub, "CREATE", sub.snapshot(), actor);
        }
        List<Location> allSubs = new ArrayList<>(existingSubs);
        allSubs.addAll(createdSubs);
        return new LocationTree(site, byCode(allSubs));
    }

    /** Deactivates a site and its sub-locations. Stock checks arrive with the inventory slice. */
    @Transactional
    public LocationTree deactivate(UUID id, String ifMatch, UUID actor) {
        return changeStatus(id, ifMatch, false, actor);
    }

    /** Reactivates a site and its sub-locations. The legal entity must be active. */
    @Transactional
    public LocationTree activate(UUID id, String ifMatch, UUID actor) {
        return changeStatus(id, ifMatch, true, actor);
    }

    private LocationTree changeStatus(UUID id, String ifMatch, boolean active, UUID actor) {
        Location site = find(id);
        requireSite(site);
        EntityTags.check(ifMatch, site.getVersion());
        if (active) {
            LegalEntity legalEntity = legalEntities.findForChildCreation(site.getLegalEntityId()).orElseThrow();
            requireActive(legalEntity);
        }
        Instant now = clock.instant();
        List<Location> subs = locations.findByParentLocationIdOrderByCodeAsc(id);
        Map<Location, Map<String, Object>> before = snapshots(site, subs);
        if (site.setSiteActive(active, actor, now)) {
            for (Location sub : subs) {
                sub.followSite(site, actor, now);
            }
            locations.flush();
            recordChanges(before, actor, active ? "ACTIVATE" : "DEACTIVATE");
        }
        return new LocationTree(site, subs);
    }

    private Location find(UUID id) {
        return locations.findById(id).orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No location " + id));
    }

    private static void requireSite(Location location) {
        if (!location.isSite()) {
            throw ApiException.conflict(SUB_LOCATION_READ_ONLY,
                    location.getCode() + " is a sub-location; change its site instead");
        }
    }

    private static void requireActive(LegalEntity legalEntity) {
        if (!legalEntity.isActive()) {
            throw ApiException.conflict(LEGAL_ENTITY_INACTIVE, "Legal entity " + legalEntity.getCode() + " is inactive");
        }
    }

    /** [UNRESOLVED-GST] Only checks ownership; no rule links the registration's state to the location's. */
    private void requireRegistrationOf(UUID taxRegistrationId, LegalEntity legalEntity) {
        if (taxRegistrationId == null) {
            return;
        }
        TaxRegistration registration = taxRegistrations.findById(taxRegistrationId)
                .orElseThrow(() -> ApiException.unprocessable(TAX_REGISTRATION_NOT_FOUND, "No tax registration " + taxRegistrationId));
        if (!registration.getLegalEntityId().equals(legalEntity.getId())) {
            throw ApiException.unprocessable(TAX_REGISTRATION_ENTITY_MISMATCH,
                    "The tax registration belongs to a different legal entity");
        }
    }

    private static List<Location> newSubLocations(Location site, UUID actor, Instant now) {
        return LocationType.SUB_LOCATION_TYPES.stream()
                .map(type -> site.newSubLocation(UuidV7.generate(), type, actor, now))
                .toList();
    }

    private void requireCodesFree(List<Location> rows) {
        List<String> taken = locations.findExistingCodes(rows.stream().map(Location::getCode).toList());
        if (!taken.isEmpty()) {
            throw codeTaken(taken);
        }
    }

    private void saveNew(List<Location> rows) {
        try {
            locations.saveAllAndFlush(rows);
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent create of the same code.
            if (ConstraintNames.of(e).filter("uk_location_code"::equals).isPresent()) {
                throw codeTaken(rows.stream().map(Location::getCode).toList());
            }
            throw e;
        }
    }

    private static ApiException codeTaken(List<String> codes) {
        return ApiException.conflict(CODE_TAKEN, "Location code already in use: " + String.join(", ", codes));
    }

    private static Map<Location, Map<String, Object>> snapshots(Location site, List<Location> subs) {
        Map<Location, Map<String, Object>> before = new LinkedHashMap<>();
        before.put(site, site.snapshot());
        for (Location sub : subs) {
            before.put(sub, sub.snapshot());
        }
        return before;
    }

    private void recordChanges(Map<Location, Map<String, Object>> before, UUID actor, String action) {
        for (Map.Entry<Location, Map<String, Object>> entry : before.entrySet()) {
            Map<String, Object> changes = Changes.between(entry.getValue(), entry.getKey().snapshot());
            if (!changes.isEmpty()) {
                recordChange(entry.getKey(), action, changes, actor);
            }
        }
    }

    private void recordChange(Location location, String action, Map<String, Object> changedFields, UUID actor) {
        String correlationId = CorrelationId.current();
        audit.record(AuditEntry.of(ENTITY_TYPE, location.getId(), action, actor, changedFields, correlationId));
        outbox.append(LocationChangedEvent.of(location), correlationId);
    }

    /** Sub-locations in code order, the same order GET returns them in. */
    private static List<Location> byCode(List<Location> rows) {
        return rows.stream().sorted(Comparator.comparing(Location::getCode)).toList();
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
