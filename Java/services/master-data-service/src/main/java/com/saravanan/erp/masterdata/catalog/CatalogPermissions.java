package com.saravanan.erp.masterdata.catalog;

/**
 * Permission strings for catalog writes (Phase 2, Section 5.3 naming). Reads need any valid token. Until the
 * access tables arrive, the strings come from the token's permissions claim (ADR 0002, decision 5).
 *
 * <p>Barcodes have their own permission because store staff may relabel stock without being allowed to
 * edit products.
 */
public final class CatalogPermissions {

    public static final String MANAGE_CATEGORY = "catalog.category.manage";
    public static final String MANAGE_BRAND = "catalog.brand.manage";
    /** Products, their variants and their unit conversions. */
    public static final String MANAGE_PRODUCT = "catalog.product.manage";
    public static final String MANAGE_BARCODE = "catalog.barcode.manage";

    private CatalogPermissions() {
    }
}
