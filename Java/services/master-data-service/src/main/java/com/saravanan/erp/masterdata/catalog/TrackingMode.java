package com.saravanan.erp.masterdata.catalog;

/**
 * How stock of a product is counted (Phase 3, Section 3.2). Decides which stock units the ledger slices
 * create at GRN and at opening stock: one per roll, one per piece, one per lot, or none.
 */
public enum TrackingMode {
    NONE(null),
    /** Fabric rolls, measured in metres. */
    ROLL("MTR"),
    /** Individually labelled pieces, for example high-value sarees. */
    PIECE("PCS"),
    LOT(null);

    private final String requiredStockUom;

    TrackingMode(String requiredStockUom) {
        this.requiredStockUom = requiredStockUom;
    }

    /** ROLL needs stock unit MTR and PIECE needs PCS; NONE and LOT accept any unit. */
    public boolean allowsStockUom(String uomCode) {
        return requiredStockUom == null || requiredStockUom.equals(uomCode);
    }

    /** The unit this mode requires, or null when any unit is allowed. */
    public String requiredStockUom() {
        return requiredStockUom;
    }
}
