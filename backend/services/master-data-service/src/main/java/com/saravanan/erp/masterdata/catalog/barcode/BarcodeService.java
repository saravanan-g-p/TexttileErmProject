package com.saravanan.erp.masterdata.catalog.barcode;

import com.saravanan.erp.masterdata.catalog.CatalogRules;
import com.saravanan.erp.masterdata.catalog.product.Product;
import com.saravanan.erp.masterdata.catalog.product.ProductRepository;
import com.saravanan.erp.masterdata.catalog.product.Variant;
import com.saravanan.erp.masterdata.catalog.product.VariantEvents;
import com.saravanan.erp.masterdata.catalog.product.VariantRepository;
import com.saravanan.erp.masterdata.catalog.product.VariantService;
import com.saravanan.erp.masterdata.support.Changes;
import com.saravanan.erp.masterdata.support.UniqueKeys;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Variant barcodes (decision D6). VARIANT codes are issued here as EAN-13 starting 21; VENDOR codes are
 * entered and may not fall in the 21 or 22 ranges. A code is never reused or reactivated.
 *
 * <p>Every change locks the variant and increments its version, writes one audit row for the barcode and one
 * variant event carrying the variant's active barcodes.
 */
@Service
public class BarcodeService {

    public static final String ENTITY_TYPE = "barcode";

    public static final String NOT_FOUND = "BARCODE_NOT_FOUND";
    public static final String TAKEN = "BARCODE_TAKEN";
    public static final String CODE_REQUIRED = "BARCODE_CODE_REQUIRED";
    public static final String CODE_NOT_ALLOWED = "BARCODE_CODE_NOT_ALLOWED";
    public static final String RESERVED_RANGE = "BARCODE_RESERVED_RANGE";
    public static final String CHECK_DIGIT_INVALID = "BARCODE_CHECK_DIGIT_INVALID";
    public static final String LIMIT_REACHED = "BARCODE_LIMIT_REACHED";
    public static final String RETIRED = "BARCODE_RETIRED";
    public static final String VARIANT_INACTIVE = "VARIANT_INACTIVE";
    public static final String PRODUCT_INACTIVE = "PRODUCT_INACTIVE";

    private final BarcodeRepository barcodes;
    private final VariantRepository variants;
    private final ProductRepository products;
    private final BarcodeCounter counter;
    private final VariantEvents events;
    private final AuditWriter audit;
    private final Clock clock;

    public BarcodeService(BarcodeRepository barcodes, VariantRepository variants, ProductRepository products,
                          BarcodeCounter counter, VariantEvents events, AuditWriter audit, Clock clock) {
        this.barcodes = barcodes;
        this.variants = variants;
        this.products = products;
        this.counter = counter;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /** A barcode with the variant and product it belongs to. */
    public record BarcodeLookup(Barcode barcode, Variant variant, Product product) {
    }

    @Transactional(readOnly = true)
    public BarcodeLookup lookup(String code) {
        Barcode barcode = barcodes.findByCode(code).orElseThrow(() -> notFound(code));
        Variant variant = variants.findById(barcode.getVariantId()).orElseThrow();
        return new BarcodeLookup(barcode, variant, products.findById(variant.getProductId()).orElseThrow());
    }

    /**
     * Issues a VARIANT barcode, or registers a VENDOR one. The variant and its product must be active, and a
     * variant holds at most 20 active barcodes.
     */
    @Transactional
    public BarcodeLookup add(UUID variantId, BarcodeType type, String vendorCode, UUID actor) {
        String code = switch (type) {
            case VARIANT -> {
                if (vendorCode != null) {
                    throw ApiException.unprocessable(CODE_NOT_ALLOWED, "VARIANT barcodes are issued by the system; send no code");
                }
                yield null;
            }
            case VENDOR -> requireVendorCode(vendorCode);
        };
        if (code != null && barcodes.existsByCode(code)) {
            throw taken(code);
        }
        Variant variant = variants.findForBarcodeChange(variantId).orElseThrow(() -> VariantService.notFound(variantId));
        Product product = products.findById(variant.getProductId()).orElseThrow();
        if (!variant.isActive()) {
            throw ApiException.conflict(VARIANT_INACTIVE, "Variant " + variant.getSkuCode() + " is inactive");
        }
        if (!product.isActive()) {
            throw ApiException.conflict(PRODUCT_INACTIVE, "Product " + product.getCode() + " is inactive");
        }
        if (barcodes.countByVariantIdAndActiveTrue(variantId) >= CatalogRules.MAX_BARCODES_PER_VARIANT) {
            throw ApiException.conflict(LIMIT_REACHED,
                    "A variant holds at most " + CatalogRules.MAX_BARCODES_PER_VARIANT + " active barcodes");
        }
        String finalCode = code != null ? code : Ean13.issue(Ean13.VARIANT_PREFIX, counter.next(Ean13.VARIANT_PREFIX));
        Barcode barcode = new Barcode(UuidV7.generate(), finalCode, variantId, type, actor, clock.instant());
        UniqueKeys.translate(() -> barcodes.saveAndFlush(barcode), Map.of("uk_barcode_code", () -> taken(finalCode)));
        record(barcode, "CREATE", barcode.snapshot(), actor);
        events.changed(product, List.of(variant));
        return new BarcodeLookup(barcode, variant, product);
    }

    /** One-way: the code stays taken and can never be reactivated or given to another variant. */
    @Transactional
    public BarcodeLookup deactivate(String code, String ifMatch, UUID actor) {
        Barcode barcode = barcodes.findForStatusChange(code).orElseThrow(() -> notFound(code));
        EntityTags.check(ifMatch, barcode.getVersion());
        if (!barcode.isActive()) {
            return lookup(code);
        }
        Variant variant = variants.findForBarcodeChange(barcode.getVariantId()).orElseThrow();
        Product product = products.findById(variant.getProductId()).orElseThrow();
        Map<String, Object> before = barcode.snapshot();
        barcode.deactivate(actor, clock.instant());
        barcodes.flush();
        record(barcode, "DEACTIVATE", Changes.between(before, barcode.snapshot()), actor);
        events.changed(product, List.of(variant));
        return new BarcodeLookup(barcode, variant, product);
    }

    /** There is no reactivation; this exists so a client gets a clear answer instead of a missing route. */
    @Transactional(readOnly = true)
    public BarcodeLookup activate(String code) {
        Barcode barcode = barcodes.findByCode(code).orElseThrow(() -> notFound(code));
        if (barcode.isActive()) {
            return lookup(code);
        }
        throw ApiException.conflict(RETIRED, "A deactivated barcode is never reactivated. Issue or register a new one");
    }

    private static String requireVendorCode(String code) {
        if (code == null || code.isBlank()) {
            throw ApiException.unprocessable(CODE_REQUIRED, "A VENDOR barcode needs its code");
        }
        if (Ean13.inReservedRange(code)) {
            throw ApiException.unprocessable(RESERVED_RANGE,
                    "Codes of 13 digits starting 21 or 22 are reserved for barcodes this system issues");
        }
        if (Ean13.looksLikeGtin(code) && !Ean13.isValidGtin(code)) {
            throw ApiException.unprocessable(CHECK_DIGIT_INVALID,
                    "This looks like a UPC, EAN-13 or GTIN-14 number but its check digit is wrong. Scan it again");
        }
        return code;
    }

    private void record(Barcode barcode, String action, Map<String, Object> changes, UUID actor) {
        audit.record(AuditEntry.of(ENTITY_TYPE, barcode.getId(), action, actor, changes, CorrelationId.current()));
    }

    private static ApiException notFound(String code) {
        return ApiException.notFound(NOT_FOUND, "No barcode " + code);
    }

    private static ApiException taken(String code) {
        return ApiException.conflict(TAKEN, "Barcode " + code + " is already in use or was used before");
    }
}
