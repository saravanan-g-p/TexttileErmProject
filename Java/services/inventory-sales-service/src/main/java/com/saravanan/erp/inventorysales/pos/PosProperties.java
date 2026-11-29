package com.saravanan.erp.inventorysales.pos;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * POS rules that are business choices ({@code erp.pos.*}). [PROVISIONAL] until the business confirms them.
 *
 * @param maxDiscountPercent the largest line discount a cashier may give; more needs pos.bill.discount-override
 * @param roundTo bills are rounded to the nearest multiple of this (0.01 means no rounding)
 */
@ConfigurationProperties("erp.pos")
public record PosProperties(BigDecimal maxDiscountPercent, BigDecimal roundTo) {

    public PosProperties {
        maxDiscountPercent = maxDiscountPercent == null ? new BigDecimal("10") : maxDiscountPercent;
        roundTo = roundTo == null || roundTo.signum() <= 0 ? new BigDecimal("0.01") : roundTo;
    }
}
