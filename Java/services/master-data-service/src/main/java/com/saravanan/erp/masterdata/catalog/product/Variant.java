package com.saravanan.erp.masterdata.catalog.product;

import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A sellable SKU of a product: one size and colour pair (Phase 3, Section 3.2). Product, SKU, size and
 * colour never change. A product with no sizes or colours stores '' rather than NULL, so the unique key on
 * (product, size, colour) also holds for it.
 *
 * <p>Deactivating the product leaves this flag alone (interpretation 2); consumers treat a variant as active
 * only when both are true.
 */
@Entity
@Table(name = "variant")
public class Variant extends AuditedEntity {

    @Column(name = "product_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID productId;

    @Column(name = "sku_code", nullable = false, updatable = false, length = 40)
    private String skuCode;

    @Column(name = "size_code", nullable = false, updatable = false, length = 10)
    private String sizeCode;

    @Column(name = "colour_code", nullable = false, updatable = false, length = 20)
    private String colourCode;

    @Convert(converter = AttributesJsonConverter.class)
    @Column(name = "attributes", columnDefinition = "json")
    private Map<String, String> attributes;

    @Column(name = "mrp", precision = 18, scale = 2)
    private BigDecimal mrp;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected Variant() {
        // for JPA
    }

    public Variant(UUID id, UUID productId, String skuCode, String sizeCode, String colourCode,
                   Map<String, String> attributes, BigDecimal mrp, UUID actor, Instant now) {
        super(id, actor, now);
        this.productId = Objects.requireNonNull(productId, "productId");
        this.skuCode = Objects.requireNonNull(skuCode, "skuCode");
        this.sizeCode = Objects.requireNonNullElse(sizeCode, "");
        this.colourCode = Objects.requireNonNullElse(colourCode, "");
        this.attributes = copy(attributes);
        this.mrp = checkMrp(mrp);
        this.active = true;
    }

    /** Changes MRP and attributes. Returns false, leaving the row untouched, when nothing changed. */
    public boolean edit(BigDecimal newMrp, Map<String, String> newAttributes, UUID actor, Instant now) {
        Map<String, String> attributesCopy = copy(newAttributes);
        boolean changed = !sameAmount(mrp, newMrp) || !attributes.equals(attributesCopy);
        if (changed) {
            mrp = checkMrp(newMrp);
            attributes = attributesCopy;
            touch(actor, now);
        }
        return changed;
    }

    public boolean setActive(boolean newActive, UUID actor, Instant now) {
        if (active == newActive) {
            return false;
        }
        active = newActive;
        touch(actor, now);
        return true;
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("productId", productId.toString());
        fields.put("sku", skuCode);
        fields.put("sizeCode", sizeCode);
        fields.put("colourCode", colourCode);
        fields.put("attributes", attributes);
        fields.put("mrp", mrp == null ? null : mrp.toPlainString());
        fields.put("active", active);
        return fields;
    }

    /** Decision D8: optional, but above zero when given. Stored with two decimals. */
    private static BigDecimal checkMrp(BigDecimal mrp) {
        if (mrp == null) {
            return null;
        }
        if (mrp.signum() <= 0) {
            throw new IllegalArgumentException("MRP must be above zero");
        }
        return mrp.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static boolean sameAmount(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static Map<String, String> copy(Map<String, String> attributes) {
        return attributes == null ? Collections.emptySortedMap() : Collections.unmodifiableSortedMap(new TreeMap<>(attributes));
    }

    public UUID getProductId() {
        return productId;
    }

    public String getSkuCode() {
        return skuCode;
    }

    /** '' when the product has no sizes. */
    public String getSizeCode() {
        return sizeCode;
    }

    /** '' when the product has no colours. */
    public String getColourCode() {
        return colourCode;
    }

    public Map<String, String> getAttributes() {
        return attributes;
    }

    public BigDecimal getMrp() {
        return mrp;
    }

    public boolean isActive() {
        return active;
    }
}
