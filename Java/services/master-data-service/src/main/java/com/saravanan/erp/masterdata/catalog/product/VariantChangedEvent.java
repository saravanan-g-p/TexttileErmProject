package com.saravanan.erp.masterdata.catalog.product;

import com.saravanan.erp.masterdata.catalog.ItemType;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code catalog.variant.changed.v1} (decision D7): the full state of one variant, its product and its active
 * barcodes, so a consumer can build its read model from events alone. Keyed by variant id.
 *
 * <p>The two parts carry their own row versions. A consumer keeps the variant part (including barcodes) by
 * {@code variant.version} and the product part (including category and brand) by {@code product.version},
 * and ignores a part older than the one it holds, so redelivery, replay and events of concurrent product and
 * variant changes are all safe. A barcode change increments the variant version.
 *
 * <p>Consumers treat the variant as active only when both {@code variant.active} and {@code product.active}
 * are true (interpretation 2).
 */
public record VariantChangedEvent(VariantPart variant, ProductPart product) {

    public static final String EVENT_TYPE = "catalog.variant.changed";
    public static final int EVENT_VERSION = 1;
    public static final String AGGREGATE_TYPE = "variant";

    public record VariantPart(UUID id, String sku, String sizeCode, String colourCode, Map<String, String> attributes,
                              BigDecimal mrp, boolean active, int version, List<String> barcodes) {
    }

    public record ProductPart(UUID id, String code, String name, ItemType itemType, TrackingMode trackingMode,
                              String stockUom, String salesUom, String purchaseUom, boolean saleable,
                              boolean purchasable, boolean manufactured, boolean active, int version,
                              UUID categoryId, String categoryCode, UUID brandId, String brandCode) {
    }

    /** The product side, shared by every variant event of one product change. */
    public static ProductPart productPart(Product product, String categoryCode, String brandCode, Map<UUID, String> uomCodes) {
        return new ProductPart(product.getId(), product.getCode(), product.getName(), product.getItemType(),
                product.getTrackingMode(), uomCodes.get(product.getStockUomId()), uomCodes.get(product.getSalesUomId()),
                uomCodes.get(product.getPurchaseUomId()), product.isSaleable(), product.isPurchasable(),
                product.isManufactured(), product.isActive(), product.getVersion(), product.getCategoryId(), categoryCode,
                product.getBrandId(), brandCode);
    }

    /** One outbox row. Empty size and colour are sent as null, as in the API. */
    public static OutboxEvent of(Variant variant, List<String> activeBarcodes, ProductPart product) {
        if (!variant.getProductId().equals(product.id())) {
            throw new IllegalArgumentException("Variant " + variant.getId() + " is not a variant of product " + product.id());
        }
        VariantPart part = new VariantPart(variant.getId(), variant.getSkuCode(), emptyToNull(variant.getSizeCode()),
                emptyToNull(variant.getColourCode()), variant.getAttributes(), variant.getMrp(), variant.isActive(),
                variant.getVersion(), List.copyOf(activeBarcodes));
        return new OutboxEvent(EVENT_TYPE, EVENT_VERSION, AGGREGATE_TYPE, variant.getId(), variant.getId().toString(),
                new VariantChangedEvent(part, product));
    }

    static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
