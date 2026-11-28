package com.saravanan.erp.masterdata.catalog.product;

import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * A dated, product-specific unit conversion: quantity in the to-unit = quantity in the from-unit x factor.
 * Rows are never changed (Phase 3); a new factor is a new row with a later effective date.
 */
@Entity
@Immutable
@Table(name = "uom_conversion")
public class UomConversion extends AuditedEntity {

    @Column(name = "product_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID productId;

    @Column(name = "from_uom_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID fromUomId;

    @Column(name = "to_uom_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID toUomId;

    @Column(name = "factor", nullable = false, updatable = false, precision = 18, scale = 6)
    private BigDecimal factor;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    protected UomConversion() {
        // for JPA
    }

    public UomConversion(UUID id, UUID productId, UUID fromUomId, UUID toUomId, BigDecimal factor, LocalDate effectiveFrom,
                         UUID actor, Instant now) {
        super(id, actor, now);
        if (fromUomId.equals(toUomId)) {
            throw new IllegalArgumentException("A conversion needs two different units");
        }
        if (factor.signum() <= 0) {
            throw new IllegalArgumentException("The factor must be above zero");
        }
        this.productId = Objects.requireNonNull(productId, "productId");
        this.fromUomId = fromUomId;
        this.toUomId = toUomId;
        this.factor = factor.setScale(6, RoundingMode.UNNECESSARY);
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("productId", productId.toString());
        fields.put("fromUomId", fromUomId.toString());
        fields.put("toUomId", toUomId.toString());
        fields.put("factor", factor.toPlainString());
        fields.put("effectiveFrom", effectiveFrom.toString());
        return fields;
    }

    public UUID getProductId() {
        return productId;
    }

    public UUID getFromUomId() {
        return fromUomId;
    }

    public UUID getToUomId() {
        return toUomId;
    }

    public BigDecimal getFactor() {
        return factor;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }
}
