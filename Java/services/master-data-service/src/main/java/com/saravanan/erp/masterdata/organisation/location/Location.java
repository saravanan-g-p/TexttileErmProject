package com.saravanan.erp.masterdata.organisation.location;

import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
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
 * Every place stock or money can sit (Phase 3, Section 3.1).
 *
 * <p>A site (head office, warehouse, branch, manufacturing unit) has no parent and carries an address.
 * A sub-location (quarantine, damaged, in-transit) belongs to one site, always holds stock, and copies its
 * site's legal entity, tax registration and state code; it is changed only through its site. Code, type,
 * parent and legal entity never change after creation.
 */
@Entity
@Table(name = "location")
public class Location extends AuditedEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 32)
    private String code;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "location_type", nullable = false, updatable = false, columnDefinition = "varchar(30)")
    private LocationType locationType;

    @Column(name = "parent_location_id", updatable = false, columnDefinition = "binary(16)")
    private UUID parentLocationId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID legalEntityId;

    /** [UNRESOLVED-GST] */
    @Column(name = "tax_registration_id", columnDefinition = "binary(16)")
    private UUID taxRegistrationId;

    @Column(name = "state_code", nullable = false, columnDefinition = "char(2)")
    private String stateCode;

    @Convert(converter = AddressJsonConverter.class)
    @Column(name = "address", columnDefinition = "json")
    private Address address;

    @Column(name = "is_stock_holding", nullable = false)
    private boolean stockHolding;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected Location() {
        // for JPA
    }

    private Location(UUID id, String code, String name, LocationType locationType, UUID parentLocationId,
                     UUID legalEntityId, UUID taxRegistrationId, String stateCode, Address address,
                     boolean stockHolding, boolean active, UUID actor, Instant now) {
        super(id, actor, now);
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.locationType = Objects.requireNonNull(locationType, "locationType");
        this.parentLocationId = parentLocationId;
        this.legalEntityId = Objects.requireNonNull(legalEntityId, "legalEntityId");
        this.taxRegistrationId = taxRegistrationId;
        this.stateCode = Objects.requireNonNull(stateCode, "stateCode");
        this.address = address;
        this.stockHolding = stockHolding;
        this.active = active;
    }

    public static Location site(UUID id, String code, String name, LocationType type, UUID legalEntityId,
                                UUID taxRegistrationId, String stateCode, Address address, boolean stockHolding,
                                UUID actor, Instant now) {
        if (!type.isSite()) {
            throw new IllegalArgumentException(type + " is not a site type");
        }
        return new Location(id, code, name, type, null, legalEntityId, taxRegistrationId, stateCode,
                Objects.requireNonNull(address, "address"), stockHolding, true, actor, now);
    }

    /** Creates one of this site's sub-locations, with the site's scope and activation state. */
    public Location newSubLocation(UUID id, LocationType type, UUID actor, Instant now) {
        if (!isSite() || type.isSite()) {
            throw new IllegalArgumentException("Sub-locations hang off sites only");
        }
        return new Location(id, type.subLocationCode(code), subLocationName(type), type, getId(), legalEntityId,
                taxRegistrationId, stateCode, null, true, active, actor, now);
    }

    /**
     * Applies an edit to a site. Returns false, and leaves the row untouched, when nothing changed.
     * Turning stock holding off is refused by the service before this point.
     */
    public boolean editSite(String newName, Address newAddress, String newStateCode, UUID newTaxRegistrationId,
                            boolean newStockHolding, UUID actor, Instant now) {
        if (!isSite()) {
            throw new IllegalStateException("Sub-locations change only through their site");
        }
        if (stockHolding && !newStockHolding) {
            throw new IllegalStateException("Stock holding cannot be turned off");
        }
        boolean changed = !name.equals(newName) || !Objects.equals(address, newAddress)
                || !stateCode.equals(newStateCode) || !Objects.equals(taxRegistrationId, newTaxRegistrationId)
                || stockHolding != newStockHolding;
        if (changed) {
            name = newName;
            address = Objects.requireNonNull(newAddress, "address");
            stateCode = newStateCode;
            taxRegistrationId = newTaxRegistrationId;
            stockHolding = newStockHolding;
            touch(actor, now);
        }
        return changed;
    }

    /** Copies the site's scope onto this sub-location. Returns false when it already matched. */
    public boolean followSite(Location site, UUID actor, Instant now) {
        if (isSite() || !site.getId().equals(parentLocationId)) {
            throw new IllegalArgumentException("Not a sub-location of " + site.getCode());
        }
        String newName = subLocationName(site, locationType);
        boolean changed = !Objects.equals(taxRegistrationId, site.taxRegistrationId)
                || !stateCode.equals(site.stateCode) || active != site.active || !name.equals(newName);
        if (changed) {
            taxRegistrationId = site.taxRegistrationId;
            stateCode = site.stateCode;
            active = site.active;
            name = newName;
            touch(actor, now);
        }
        return changed;
    }

    /** Activates or deactivates a site. Returns false when it was already in that state. */
    public boolean setSiteActive(boolean newActive, UUID actor, Instant now) {
        if (!isSite()) {
            throw new IllegalStateException("Sub-locations change only through their site");
        }
        if (active == newActive) {
            return false;
        }
        active = newActive;
        touch(actor, now);
        return true;
    }

    public boolean isSite() {
        return locationType.isSite();
    }

    /** Business fields for audit rows and events. */
    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", code);
        fields.put("name", name);
        fields.put("locationType", locationType.name());
        fields.put("parentLocationId", parentLocationId == null ? null : parentLocationId.toString());
        fields.put("legalEntityId", legalEntityId.toString());
        fields.put("taxRegistrationId", taxRegistrationId == null ? null : taxRegistrationId.toString());
        fields.put("stateCode", stateCode);
        fields.put("address", address);
        fields.put("stockHolding", stockHolding);
        fields.put("active", active);
        return fields;
    }

    private String subLocationName(LocationType type) {
        return subLocationName(this, type);
    }

    private static String subLocationName(Location site, LocationType type) {
        String suffix = switch (type) {
            case QUARANTINE -> " - Quarantine";
            case DAMAGED -> " - Damaged";
            case IN_TRANSIT -> " - In transit";
            default -> throw new IllegalArgumentException(type + " is not a sub-location type");
        };
        int room = 120 - suffix.length();
        String base = site.name.length() > room ? site.name.substring(0, room).strip() : site.name;
        return base + suffix;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public LocationType getLocationType() {
        return locationType;
    }

    public UUID getParentLocationId() {
        return parentLocationId;
    }

    /** The site this row belongs to: itself for a site, its parent for a sub-location. */
    public UUID getSiteId() {
        return isSite() ? getId() : parentLocationId;
    }

    public UUID getLegalEntityId() {
        return legalEntityId;
    }

    public UUID getTaxRegistrationId() {
        return taxRegistrationId;
    }

    public String getStateCode() {
        return stateCode;
    }

    public Address getAddress() {
        return address;
    }

    public boolean isStockHolding() {
        return stockHolding;
    }

    public boolean isActive() {
        return active;
    }
}
