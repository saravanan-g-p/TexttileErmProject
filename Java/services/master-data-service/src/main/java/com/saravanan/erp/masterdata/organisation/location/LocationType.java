package com.saravanan.erp.masterdata.organisation.location;

import java.util.List;

/**
 * Location types (Phase 3, Section 3.1). Sites are created by users. Sub-locations are created by the
 * service with their site (H5): each stock-holding site has one of each, and none is ever created per
 * transfer.
 */
public enum LocationType {
    HEAD_OFFICE(null),
    WAREHOUSE(null),
    BRANCH(null),
    MANUFACTURING(null),
    /** Stock dispatched to this site and not yet received. Example code: TRANSIT-BR-01. */
    IN_TRANSIT("TRANSIT"),
    /** QC-rejected stock waiting for a purchase return (H8). */
    QUARANTINE("QUARANTINE"),
    /** Stock received or found damaged. */
    DAMAGED("DAMAGED");

    /** Sub-location types, in the order they are created. */
    public static final List<LocationType> SUB_LOCATION_TYPES = List.of(QUARANTINE, DAMAGED, IN_TRANSIT);

    private final String codePrefix;

    LocationType(String codePrefix) {
        this.codePrefix = codePrefix;
    }

    public boolean isSite() {
        return codePrefix == null;
    }

    /** The sub-location code for a site, for example {@code TRANSIT-BR-01}. At most 31 characters. */
    public String subLocationCode(String siteCode) {
        if (isSite()) {
            throw new IllegalStateException(this + " is not a sub-location type");
        }
        return codePrefix + "-" + siteCode;
    }
}
