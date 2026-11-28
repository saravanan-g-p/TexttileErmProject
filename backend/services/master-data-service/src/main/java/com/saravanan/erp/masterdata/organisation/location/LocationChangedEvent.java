package com.saravanan.erp.masterdata.organisation.location;

import com.saravanan.erp.platform.outbox.OutboxEvent;
import java.util.UUID;

/**
 * {@code org.location.changed.v1} (Phase 2, Section 2): the full state of one location after a create or
 * change. Consumers keep it in their {@code rm_location} read model and ignore a version older than the one
 * they hold, so redelivery and replay are safe. The key is the site id, so a site and its sub-locations stay
 * in order on one partition.
 */
public record LocationChangedEvent(
        UUID locationId,
        String code,
        String name,
        LocationType locationType,
        UUID parentLocationId,
        UUID siteLocationId,
        UUID legalEntityId,
        UUID taxRegistrationId,
        String stateCode,
        Address address,
        boolean stockHolding,
        boolean active,
        int version) {

    public static final String EVENT_TYPE = "org.location.changed";
    public static final int EVENT_VERSION = 1;
    public static final String AGGREGATE_TYPE = "location";

    static OutboxEvent of(Location location) {
        LocationChangedEvent data = new LocationChangedEvent(location.getId(), location.getCode(), location.getName(),
                location.getLocationType(), location.getParentLocationId(), location.getSiteId(),
                location.getLegalEntityId(), location.getTaxRegistrationId(), location.getStateCode(),
                location.getAddress(), location.isStockHolding(), location.isActive(), location.getVersion());
        return new OutboxEvent(EVENT_TYPE, EVENT_VERSION, AGGREGATE_TYPE, location.getId(),
                location.getSiteId().toString(), data);
    }
}
