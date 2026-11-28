package com.saravanan.erp.inventorysales.stock;

/**
 * Why stock moved (Phase 3, Section 5). The sign of a ledger row is fixed by its type. Internal moves
 * (transfers and roll splits) shift stock between locations or units without changing the company's total,
 * so they never change the moving average cost.
 */
public enum MovementType {
    OPENING(1, false),
    GRN_RECEIPT(1, false),
    /** QC-rejected goods received into the site's QUARANTINE location (H8). */
    QC_REJECT(1, false),
    PURCHASE_RETURN(-1, false),
    SALE(-1, false),
    SALE_RETURN(1, false),
    TRANSFER_OUT(-1, true),
    TRANSFER_IN(1, true),
    TRANSIT_SHORTAGE(-1, false),
    ADJUSTMENT_IN(1, false),
    ADJUSTMENT_OUT(-1, false),
    PRODUCTION_ISSUE(-1, false),
    PRODUCTION_RECEIPT(1, false),
    UNIT_SPLIT_OUT(-1, true),
    UNIT_SPLIT_IN(1, true);

    private final int sign;
    private final boolean internal;

    MovementType(int sign, boolean internal) {
        this.sign = sign;
        this.internal = internal;
    }

    public int sign() {
        return sign;
    }

    public boolean receipt() {
        return sign > 0;
    }

    public boolean internal() {
        return internal;
    }
}
