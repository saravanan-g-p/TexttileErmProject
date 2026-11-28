package com.saravanan.erp.inventorysales.stock;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One line to post. {@code quantity} is always positive; the type gives the direction.
 *
 * @param stockUnitId the roll, piece or lot, required for tracked variants and null otherwise
 * @param unitCost cost per stock unit for a receipt; null on an issue (the unit's cost or the moving average
 *                 is used) and on a receipt that should come in at the current average
 */
public record Movement(MovementType type, UUID locationId, UUID variantId, UUID stockUnitId, BigDecimal quantity,
                       BigDecimal unitCost) {

    public Movement {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(locationId, "locationId");
        Objects.requireNonNull(variantId, "variantId");
        Objects.requireNonNull(quantity, "quantity");
        if (quantity.signum() <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        if (unitCost != null && unitCost.signum() < 0) {
            throw new IllegalArgumentException("unitCost must not be negative");
        }
    }

    public static Movement of(MovementType type, UUID locationId, UUID variantId, UUID stockUnitId, BigDecimal quantity) {
        return new Movement(type, locationId, variantId, stockUnitId, quantity, null);
    }

    BigDecimal signedQuantity() {
        return type.sign() > 0 ? quantity : quantity.negate();
    }
}
