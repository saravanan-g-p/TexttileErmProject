package com.saravanan.erp.inventorysales.stock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One stock ledger row as written and as shown on the stock card. Quantity and value are signed. */
public record LedgerRow(UUID id, Instant postedAt, LocalDate businessDate, UUID locationId, UUID variantId, UUID stockUnitId,
                        String movementType, BigDecimal quantity, BigDecimal unitCost, BigDecimal value,
                        BigDecimal balanceAfter, String sourceType, UUID sourceId, String sourceNumber, String reasonCode) {
}
