package com.saravanan.erp.masterdata.catalog.product;

import static com.saravanan.erp.masterdata.catalog.CatalogRules.ATTRIBUTE_KEY_PATTERN;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.ATTRIBUTE_VALUE_MAX;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.CODE_MESSAGE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.CODE_PATTERN;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.COLOUR_MESSAGE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.COLOUR_PATTERN;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.MAX_ATTRIBUTES;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.MAX_VARIANTS_PER_PRODUCT;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.PRODUCT_NAME_MAX;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.SIZE_MESSAGE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.SIZE_PATTERN;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.SKU_MESSAGE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.SKU_PATTERN;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.UOM_CODE_PATTERN;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.saravanan.erp.masterdata.catalog.ItemType;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.masterdata.catalog.barcode.Barcode;
import com.saravanan.erp.masterdata.catalog.barcode.BarcodeType;
import com.saravanan.erp.masterdata.catalog.product.ProductService.ProductView;
import com.saravanan.erp.masterdata.catalog.product.VariantService.NewVariant;
import com.saravanan.erp.masterdata.catalog.uom.Uom;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request and response bodies for {@code /products}, {@code /variants} and conversions. */
public final class ProductDtos {

    private ProductDtos() {
    }

    public record CreateProductRequest(
            @NotNull @Pattern(regexp = CODE_PATTERN, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = PRODUCT_NAME_MAX) String name,
            @NotNull UUID categoryId,
            UUID brandId,
            @NotNull ItemType itemType,
            TrackingMode trackingMode,
            @NotNull @Pattern(regexp = UOM_CODE_PATTERN) String stockUom,
            @Pattern(regexp = UOM_CODE_PATTERN) String salesUom,
            @Pattern(regexp = UOM_CODE_PATTERN) String purchaseUom,
            @NotNull Boolean saleable,
            @NotNull Boolean purchasable,
            @NotNull Boolean manufactured,
            @Size(max = MAX_VARIANTS_PER_PRODUCT) List<@NotNull @Valid NewVariantRequest> variants) {
    }

    /**
     * Replaces the editable fields. Item type, tracking mode and stock unit may be sent back as read; a
     * different value is refused with 409 because they never change (decision D4).
     */
    public record UpdateProductRequest(
            @NotBlank @Size(max = PRODUCT_NAME_MAX) String name,
            @NotNull UUID categoryId,
            UUID brandId,
            @NotNull @Pattern(regexp = UOM_CODE_PATTERN) String salesUom,
            @NotNull @Pattern(regexp = UOM_CODE_PATTERN) String purchaseUom,
            @NotNull Boolean saleable,
            @NotNull Boolean purchasable,
            @NotNull Boolean manufactured,
            ItemType itemType,
            TrackingMode trackingMode,
            @Pattern(regexp = UOM_CODE_PATTERN) String stockUom) {
    }

    /** No SKU means it is derived as {product}-{colour}-{size}. */
    public record NewVariantRequest(
            @Pattern(regexp = SKU_PATTERN, message = SKU_MESSAGE) String sku,
            @Pattern(regexp = SIZE_PATTERN, message = SIZE_MESSAGE) String sizeCode,
            @Pattern(regexp = COLOUR_PATTERN, message = COLOUR_MESSAGE) String colourCode,
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 2) BigDecimal mrp,
            @Size(max = MAX_ATTRIBUTES) Map<@NotNull @Pattern(regexp = ATTRIBUTE_KEY_PATTERN) String,
                    @NotNull @Size(max = ATTRIBUTE_VALUE_MAX) String> attributes) {

        NewVariant toNewVariant() {
            return new NewVariant(sku, sizeCode, colourCode, mrp, attributes);
        }
    }

    /** Replaces MRP and attributes; a missing MRP clears it (decision D8). */
    public record UpdateVariantRequest(
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 2) BigDecimal mrp,
            @Size(max = MAX_ATTRIBUTES) Map<@NotNull @Pattern(regexp = ATTRIBUTE_KEY_PATTERN) String,
                    @NotNull @Size(max = ATTRIBUTE_VALUE_MAX) String> attributes) {
    }

    /** Quantity in toUom = quantity in fromUom x factor. A missing date means today's business date. */
    public record CreateConversionRequest(
            @NotNull @Pattern(regexp = UOM_CODE_PATTERN) String fromUom,
            @NotNull @Pattern(regexp = UOM_CODE_PATTERN) String toUom,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 6) BigDecimal factor,
            LocalDate effectiveFrom) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductResponse(
            UUID id,
            String code,
            String name,
            UUID categoryId,
            UUID brandId,
            ItemType itemType,
            TrackingMode trackingMode,
            String stockUom,
            String salesUom,
            String purchaseUom,
            boolean saleable,
            boolean purchasable,
            boolean manufactured,
            boolean active,
            Instant createdAt,
            Instant updatedAt,
            int version,
            List<VariantResponse> variants,
            List<ConversionResponse> conversions) {

        static ProductResponse summary(Product product, Map<UUID, Uom> uoms) {
            return of(product, uoms, null, null);
        }

        static ProductResponse of(ProductView view) {
            return of(view.product(), view.uoms(), view.variants().stream().map(VariantResponse::of).toList(),
                    view.conversions().stream().map(conversion -> ConversionResponse.of(conversion, view.uoms())).toList());
        }

        private static ProductResponse of(Product product, Map<UUID, Uom> uoms, List<VariantResponse> variants,
                                          List<ConversionResponse> conversions) {
            return new ProductResponse(product.getId(), product.getCode(), product.getName(), product.getCategoryId(),
                    product.getBrandId(), product.getItemType(), product.getTrackingMode(),
                    uoms.get(product.getStockUomId()).getCode(), uoms.get(product.getSalesUomId()).getCode(),
                    uoms.get(product.getPurchaseUomId()).getCode(), product.isSaleable(), product.isPurchasable(),
                    product.isManufactured(), product.isActive(), product.getCreatedAt(), product.getUpdatedAt(),
                    product.getVersion(), variants, conversions);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record VariantResponse(
            UUID id,
            UUID productId,
            String sku,
            String sizeCode,
            String colourCode,
            Map<String, String> attributes,
            BigDecimal mrp,
            boolean active,
            Instant createdAt,
            Instant updatedAt,
            int version,
            List<BarcodeSummary> barcodes) {

        public static VariantResponse of(Variant variant) {
            return of(variant, null);
        }

        public static VariantResponse of(Variant variant, List<Barcode> barcodes) {
            return new VariantResponse(variant.getId(), variant.getProductId(), variant.getSkuCode(),
                    VariantChangedEvent.emptyToNull(variant.getSizeCode()), VariantChangedEvent.emptyToNull(variant.getColourCode()),
                    variant.getAttributes(), variant.getMrp(), variant.isActive(), variant.getCreatedAt(),
                    variant.getUpdatedAt(), variant.getVersion(),
                    barcodes == null ? null : barcodes.stream().map(BarcodeSummary::of).toList());
        }
    }

    public record BarcodeSummary(String code, BarcodeType barcodeType, boolean active) {

        static BarcodeSummary of(Barcode barcode) {
            return new BarcodeSummary(barcode.getCode(), barcode.getBarcodeType(), barcode.isActive());
        }
    }

    public record ConversionResponse(UUID id, String fromUom, String toUom, BigDecimal factor, LocalDate effectiveFrom,
                                     Instant createdAt) {

        static ConversionResponse of(UomConversion conversion, Map<UUID, Uom> uoms) {
            return new ConversionResponse(conversion.getId(), uoms.get(conversion.getFromUomId()).getCode(),
                    uoms.get(conversion.getToUomId()).getCode(), conversion.getFactor(), conversion.getEffectiveFrom(),
                    conversion.getCreatedAt());
        }
    }
}
