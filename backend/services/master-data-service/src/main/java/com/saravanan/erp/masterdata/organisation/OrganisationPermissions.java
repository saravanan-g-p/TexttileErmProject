package com.saravanan.erp.masterdata.organisation;

/**
 * Permission strings for organisation writes (Phase 2, Section 5.3 naming). Reads need any valid token.
 * Until the access tables arrive (V3), the strings come from the token's permissions claim.
 */
public final class OrganisationPermissions {

    public static final String MANAGE_LEGAL_ENTITY = "org.legal-entity.manage";
    public static final String MANAGE_TAX_REGISTRATION = "org.tax-registration.manage";
    public static final String MANAGE_LOCATION = "org.location.manage";

    private OrganisationPermissions() {
    }
}
