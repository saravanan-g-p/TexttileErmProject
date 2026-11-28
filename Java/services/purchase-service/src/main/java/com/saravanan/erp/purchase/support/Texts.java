package com.saravanan.erp.purchase.support;

import java.math.BigDecimal;

/** Small text and number helpers shared by the purchasing documents. */
public final class Texts {

    private Texts() {
    }

    public static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
