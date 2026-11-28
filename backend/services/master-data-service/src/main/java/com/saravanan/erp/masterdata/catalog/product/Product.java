package com.saravanan.erp.masterdata.catalog.product;

import com.saravanan.erp.masterdata.catalog.CatalogRules;
import com.saravanan.erp.masterdata.catalog.ItemType;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A style or article (Phase 3, Section 3.2). Code, item type, tracking mode and stock unit never change after
 * creation (decision D4): every ledger quantity is in the stock unit, and the tracking mode decides which
 * stock units exist.
 */
@Entity
@Table(name = "product")
public class Product extends AuditedEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "category_id", nullable = false, columnDefinition = "binary(16)")
    private UUID categoryId;

    @Column(name = "brand_id", columnDefinition = "binary(16)")
    private UUID brandId;

    @Column(name = "stock_uom_id", nullable = false, updatable = false, columnDefinition = "binary(16)")
    private UUID stockUomId;

    @Column(name = "sales_uom_id", nullable = false, columnDefinition = "binary(16)")
    private UUID salesUomId;

    @Column(name = "purchase_uom_id", nullable = false, columnDefinition = "binary(16)")
    private UUID purchaseUomId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "item_type", nullable = false, updatable = false, columnDefinition = "varchar(20)")
    private ItemType itemType;

    @Column(name = "is_saleable", nullable = false)
    private boolean saleable;

    @Column(name = "is_purchasable", nullable = false)
    private boolean purchasable;

    @Column(name = "is_manufactured", nullable = false)
    private boolean manufactured;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "tracking_mode", nullable = false, updatable = false, columnDefinition = "varchar(10)")
    private TrackingMode trackingMode;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected Product() {
        // for JPA
    }

    /** The editable fields, as one value so create and update apply the same rules. */
    public record Details(String name, UUID categoryId, UUID brandId, UUID salesUomId, UUID purchaseUomId,
                         boolean saleable, boolean purchasable, boolean manufactured) {

        public Details {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(categoryId, "categoryId");
            Objects.requireNonNull(salesUomId, "salesUomId");
            Objects.requireNonNull(purchaseUomId, "purchaseUomId");
            if (!CatalogRules.hasAUse(saleable, purchasable, manufactured)) {
                throw new IllegalArgumentException("A product must be saleable, purchasable or manufactured");
            }
        }
    }

    public Product(UUID id, String code, ItemType itemType, TrackingMode trackingMode, UUID stockUomId, Details details,
                   UUID actor, Instant now) {
        super(id, actor, now);
        this.code = Objects.requireNonNull(code, "code");
        this.itemType = Objects.requireNonNull(itemType, "itemType");
        this.trackingMode = Objects.requireNonNull(trackingMode, "trackingMode");
        this.stockUomId = Objects.requireNonNull(stockUomId, "stockUomId");
        this.active = true;
        apply(details);
    }

    /** Applies an edit. Returns false, leaving the row untouched, when nothing changed. */
    public boolean edit(Details details, UUID actor, Instant now) {
        if (details.equals(details())) {
            return false;
        }
        apply(details);
        touch(actor, now);
        return true;
    }

    public boolean setActive(boolean newActive, UUID actor, Instant now) {
        if (active == newActive) {
            return false;
        }
        active = newActive;
        touch(actor, now);
        return true;
    }

    public Details details() {
        return new Details(name, categoryId, brandId, salesUomId, purchaseUomId, saleable, purchasable, manufactured);
    }

    private void apply(Details details) {
        name = details.name();
        categoryId = details.categoryId();
        brandId = details.brandId();
        salesUomId = details.salesUomId();
        purchaseUomId = details.purchaseUomId();
        saleable = details.saleable();
        purchasable = details.purchasable();
        manufactured = details.manufactured();
    }

    /** Business fields for audit rows. Units are ids here; responses and events carry their codes. */
    public Map<String, Object> snapshot() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", code);
        fields.put("name", name);
        fields.put("categoryId", categoryId.toString());
        fields.put("brandId", brandId == null ? null : brandId.toString());
        fields.put("itemType", itemType.name());
        fields.put("trackingMode", trackingMode.name());
        fields.put("stockUomId", stockUomId.toString());
        fields.put("salesUomId", salesUomId.toString());
        fields.put("purchaseUomId", purchaseUomId.toString());
        fields.put("saleable", saleable);
        fields.put("purchasable", purchasable);
        fields.put("manufactured", manufactured);
        fields.put("active", active);
        return fields;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public UUID getCategoryId() {
        return categoryId;
    }

    public UUID getBrandId() {
        return brandId;
    }

    public UUID getStockUomId() {
        return stockUomId;
    }

    public UUID getSalesUomId() {
        return salesUomId;
    }

    public UUID getPurchaseUomId() {
        return purchaseUomId;
    }

    public ItemType getItemType() {
        return itemType;
    }

    public boolean isSaleable() {
        return saleable;
    }

    public boolean isPurchasable() {
        return purchasable;
    }

    public boolean isManufactured() {
        return manufactured;
    }

    public TrackingMode getTrackingMode() {
        return trackingMode;
    }

    public boolean isActive() {
        return active;
    }
}
