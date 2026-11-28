package com.saravanan.erp.masterdata.catalog;

import java.util.Objects;
import java.util.StringJoiner;

/**
 * Field formats and limits for the catalog, in one place so request validation, the services and the
 * tests agree. Nothing here is a GST or HSN rule (decision D3).
 */
public final class CatalogRules {

    /** Category, brand and product codes: the slice 1 pattern. */
    public static final String CODE_PATTERN = "[A-Z0-9][A-Z0-9-]{0,19}";
    public static final String CODE_MESSAGE = "must be 1 to 20 upper-case letters, digits or hyphens";

    /** Unit codes such as MTR or PCS. */
    public static final String UOM_CODE_PATTERN = "[A-Z0-9]{1,10}";

    /** Free upper-case size token, for example M, XL, 42 or 5.5 (interpretation 8). */
    public static final String SIZE_PATTERN = "[A-Z0-9][A-Z0-9.-]{0,9}";
    public static final String SIZE_MESSAGE = "must be 1 to 10 upper-case letters, digits, dots or hyphens";

    /** Free upper-case colour token, for example MAROON or RED-GOLD (interpretation 8). */
    public static final String COLOUR_PATTERN = "[A-Z0-9][A-Z0-9-]{0,19}";
    public static final String COLOUR_MESSAGE = "must be 1 to 20 upper-case letters, digits or hyphens";

    public static final String SKU_PATTERN = "[A-Z0-9][A-Z0-9.-]{0,39}";
    public static final String SKU_MESSAGE = "must be 1 to 40 upper-case letters, digits, dots or hyphens";
    public static final int SKU_MAX = 40;

    /**
     * Entered vendor barcodes: letters, digits, dot, hyphen and underscore, up to 30 characters. Case is kept,
     * because Code 128 labels can carry lower case. Characters that would break a URL path or the
     * {@code :deactivate} suffix are excluded.
     */
    public static final String VENDOR_BARCODE_PATTERN = "[0-9A-Za-z][0-9A-Za-z._-]{0,29}";
    public static final String VENDOR_BARCODE_MESSAGE = "must be 1 to 30 letters, digits, dots, hyphens or underscores";

    public static final int CATEGORY_NAME_MAX = 120;
    public static final int BRAND_NAME_MAX = 120;
    public static final int PRODUCT_NAME_MAX = 200;

    /** Interpretation 5. */
    public static final int MAX_CATEGORY_DEPTH = 5;
    /** Interpretation 7: bounds the event fan-out of a product change. */
    public static final int MAX_VARIANTS_PER_PRODUCT = 500;
    /** Active barcodes on one variant. */
    public static final int MAX_BARCODES_PER_VARIANT = 20;

    public static final int MAX_ATTRIBUTES = 20;
    public static final String ATTRIBUTE_KEY_PATTERN = "[a-zA-Z][a-zA-Z0-9_]{0,39}";
    public static final int ATTRIBUTE_VALUE_MAX = 200;

    private CatalogRules() {
    }

    /**
     * The SKU used when none is given: {@code {product}-{colour}-{size}}, leaving out an empty colour or
     * size (interpretation 8). The result can exceed {@link #SKU_MAX}; the caller refuses it then.
     */
    public static String deriveSku(String productCode, String colourCode, String sizeCode) {
        StringJoiner sku = new StringJoiner("-");
        sku.add(Objects.requireNonNull(productCode, "productCode"));
        if (colourCode != null && !colourCode.isEmpty()) {
            sku.add(colourCode);
        }
        if (sizeCode != null && !sizeCode.isEmpty()) {
            sku.add(sizeCode);
        }
        return sku.toString();
    }

    /** Phase 3: at least one of saleable, purchasable and manufactured. */
    public static boolean hasAUse(boolean saleable, boolean purchasable, boolean manufactured) {
        return saleable || purchasable || manufactured;
    }
}
