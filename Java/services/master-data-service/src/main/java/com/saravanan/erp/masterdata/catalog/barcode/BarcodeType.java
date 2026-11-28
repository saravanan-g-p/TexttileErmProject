package com.saravanan.erp.masterdata.catalog.barcode;

/** Where a variant barcode came from (decision D6). */
public enum BarcodeType {
    /** Issued by this service as EAN-13 starting 21. */
    VARIANT,
    /** Printed by the supplier and entered or scanned in. */
    VENDOR
}
