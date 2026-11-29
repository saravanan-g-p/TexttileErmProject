package com.saravanan.erp.inventorysales.stock;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A set of movements from one source document, posted together or not at all.
 *
 * @param sourceType the document kind, for example GRN, BILL, TRANSFER or ADJUSTMENT
 * @param sourceNumber the document number shown on the stock card, when it has one
 * @param businessDate the IST business date; null means today
 */
public record Posting(String sourceType, UUID sourceId, String sourceNumber, LocalDate businessDate, String reasonCode,
                     UUID actorId, List<Movement> movements) {

    public Posting {
        Objects.requireNonNull(sourceType, "sourceType");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(actorId, "actorId");
        movements = List.copyOf(movements);
        if (movements.isEmpty()) {
            throw new IllegalArgumentException("A posting needs at least one movement");
        }
    }
}
