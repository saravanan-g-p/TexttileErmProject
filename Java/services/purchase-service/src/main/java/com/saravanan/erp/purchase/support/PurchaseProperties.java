package com.saravanan.erp.purchase.support;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Purchasing tolerances ({@code erp.purchase.*}). [PROVISIONAL] defaults until the business confirms them:
 * fabric rolls rarely measure exactly what was ordered, so a GRN may exceed the order by a few percent.
 *
 * @param overReceiptPercent how far received quantity may exceed the ordered quantity, per order line
 * @param priceTolerancePercent how far an invoice price may differ from the received price and still match
 */
@ConfigurationProperties("erp.purchase")
public record PurchaseProperties(BigDecimal overReceiptPercent, BigDecimal priceTolerancePercent) {

    public PurchaseProperties {
        overReceiptPercent = overReceiptPercent == null ? new BigDecimal("5") : overReceiptPercent;
        priceTolerancePercent = priceTolerancePercent == null ? BigDecimal.ZERO : priceTolerancePercent;
    }
}
