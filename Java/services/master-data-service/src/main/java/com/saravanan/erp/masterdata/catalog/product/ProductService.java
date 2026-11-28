package com.saravanan.erp.masterdata.catalog.product;

import com.saravanan.erp.masterdata.catalog.CatalogRules;
import com.saravanan.erp.masterdata.catalog.ItemType;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.masterdata.catalog.brand.Brand;
import com.saravanan.erp.masterdata.catalog.brand.BrandRepository;
import com.saravanan.erp.masterdata.catalog.brand.BrandService;
import com.saravanan.erp.masterdata.catalog.category.Category;
import com.saravanan.erp.masterdata.catalog.category.CategoryRepository;
import com.saravanan.erp.masterdata.catalog.category.CategoryService;
import com.saravanan.erp.masterdata.catalog.product.VariantService.NewVariant;
import com.saravanan.erp.masterdata.catalog.uom.Uom;
import com.saravanan.erp.masterdata.catalog.uom.Uoms;
import com.saravanan.erp.masterdata.support.Changes;
import com.saravanan.erp.masterdata.support.SearchPatterns;
import com.saravanan.erp.masterdata.support.UniqueKeys;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Products and their unit conversions. A product change that the variant event carries writes one
 * {@code catalog.variant.changed.v1} row per variant of the product, at most 500 (decision D7).
 */
@Service
public class ProductService {

    public static final String ENTITY_TYPE = "product";
    public static final String CONVERSION_ENTITY_TYPE = "uom_conversion";

    public static final String NOT_FOUND = "PRODUCT_NOT_FOUND";
    public static final String CODE_TAKEN = "CODE_TAKEN";
    public static final String CATEGORY_NOT_FOUND = "CATEGORY_NOT_FOUND";
    public static final String BRAND_NOT_FOUND = "BRAND_NOT_FOUND";
    public static final String NEEDS_A_USE = "PRODUCT_NEEDS_A_USE";
    public static final String TRACKING_MODE_UOM_MISMATCH = "TRACKING_MODE_UOM_MISMATCH";
    public static final String CONVERSION_MISSING = "UOM_CONVERSION_MISSING";
    public static final String ITEM_TYPE_IMMUTABLE = "ITEM_TYPE_IMMUTABLE";
    public static final String TRACKING_MODE_IMMUTABLE = "TRACKING_MODE_IMMUTABLE";
    public static final String STOCK_UOM_IMMUTABLE = "STOCK_UOM_IMMUTABLE";
    public static final String CONVERSION_SAME_UNIT = "UOM_CONVERSION_SAME_UNIT";
    public static final String CONVERSION_EXISTS = "CONVERSION_EXISTS";

    private final ProductRepository products;
    private final VariantRepository variants;
    private final UomConversionRepository conversions;
    private final CategoryRepository categories;
    private final BrandRepository brands;
    private final Uoms uoms;
    private final VariantService variantService;
    private final VariantEvents events;
    private final AuditWriter audit;
    private final Clock clock;

    public ProductService(ProductRepository products, VariantRepository variants, UomConversionRepository conversions,
                          CategoryRepository categories, BrandRepository brands, Uoms uoms, VariantService variantService,
                          VariantEvents events, AuditWriter audit, Clock clock) {
        this.products = products;
        this.variants = variants;
        this.conversions = conversions;
        this.categories = categories;
        this.brands = brands;
        this.uoms = uoms;
        this.variantService = variantService;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /** A new product. A null tracking mode takes the category's default; null sales or purchase units take the stock unit. */
    public record NewProduct(String code, String name, UUID categoryId, UUID brandId, ItemType itemType,
                             TrackingMode trackingMode, String stockUom, String salesUom, String purchaseUom,
                             boolean saleable, boolean purchasable, boolean manufactured) {
    }

    /**
     * A full replacement of the editable fields. Item type, tracking mode and stock unit may be repeated, and
     * are refused with 409 when they differ from the stored values (decision D4).
     */
    public record ProductChange(String name, UUID categoryId, UUID brandId, String salesUom, String purchaseUom,
                                boolean saleable, boolean purchasable, boolean manufactured,
                                ItemType itemType, TrackingMode trackingMode, String stockUom) {
    }

    public record ProductFilter(UUID categoryId, UUID brandId, ItemType itemType, TrackingMode trackingMode, Boolean active,
                                String query) {
    }

    /** A product with its variants and conversions, and every unit by id for rendering codes. */
    public record ProductView(Product product, List<Variant> variants, List<UomConversion> conversions, Map<UUID, Uom> uoms) {
    }

    @Transactional(readOnly = true)
    public Page<Product> search(ProductFilter filter, int page, int size) {
        Specification<Product> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (filter.categoryId() != null) {
                predicates.add(cb.equal(root.get("categoryId"), filter.categoryId()));
            }
            if (filter.brandId() != null) {
                predicates.add(cb.equal(root.get("brandId"), filter.brandId()));
            }
            if (filter.itemType() != null) {
                predicates.add(cb.equal(root.get("itemType"), filter.itemType()));
            }
            if (filter.trackingMode() != null) {
                predicates.add(cb.equal(root.get("trackingMode"), filter.trackingMode()));
            }
            if (filter.active() != null) {
                predicates.add(cb.equal(root.get("active"), filter.active()));
            }
            if (SearchPatterns.present(filter.query())) {
                predicates.add(SearchPatterns.codeOrNamePrefix(cb, root.get("code"), root.get("name"), filter.query()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return products.findAll(specification, PageRequest.of(page, size, Sort.by("code")));
    }

    @Transactional(readOnly = true)
    public ProductView get(UUID id) {
        return view(find(id));
    }

    @Transactional(readOnly = true)
    public Map<UUID, Uom> uomsById() {
        return uoms.byId();
    }

    /**
     * Creates a product and, optionally, its first variants in one transaction: one audit row per row
     * written and one event per variant.
     */
    @Transactional
    public ProductView create(NewProduct request, List<NewVariant> firstVariants, UUID actor) {
        requireAUse(request.saleable(), request.purchasable(), request.manufactured());
        if (products.existsByCode(request.code())) {
            throw codeTaken(request.code());
        }
        Category category = lockCategory(request.categoryId());
        if (request.brandId() != null) {
            lockBrand(request.brandId());
        }
        Uom stock = uoms.activeByCode(request.stockUom());
        TrackingMode mode = request.trackingMode() != null ? request.trackingMode() : category.getDefaultTrackingMode();
        if (!mode.allowsStockUom(stock.getCode())) {
            throw ApiException.unprocessable(TRACKING_MODE_UOM_MISMATCH,
                    mode + " tracking needs stock unit " + mode.requiredStockUom() + ", not " + stock.getCode());
        }
        // A new product has no conversions yet, so its sales and purchase units can only be the stock unit.
        Uom sales = transactingUnit(null, stock, request.salesUom(), "sales");
        Uom purchase = transactingUnit(null, stock, request.purchaseUom(), "purchase");

        Product product = new Product(UuidV7.generate(), request.code(), request.itemType(), mode, stock.getId(),
                new Product.Details(request.name().strip(), category.getId(), request.brandId(), sales.getId(),
                        purchase.getId(), request.saleable(), request.purchasable(), request.manufactured()),
                actor, clock.instant());
        UniqueKeys.translate(() -> products.saveAndFlush(product), Map.of("uk_product_code", () -> codeTaken(request.code())));
        record(ENTITY_TYPE, product.getId(), "CREATE", product.snapshot(), actor);
        variantService.create(product, firstVariants, actor);
        return view(product);
    }

    /**
     * Replaces name, category, brand, sales and purchase unit and the three flags. A new category or brand
     * must be active (interpretation 4); a new sales or purchase unit must equal the stock unit or have a
     * conversion to it in effect today (interpretation 6).
     */
    @Transactional
    public ProductView update(UUID id, String ifMatch, ProductChange change, UUID actor) {
        Product product = find(id);
        EntityTags.check(ifMatch, product.getVersion());
        Map<UUID, Uom> units = uoms.byId();
        Uom stock = units.get(product.getStockUomId());
        if (change.itemType() != null && change.itemType() != product.getItemType()) {
            throw ApiException.conflict(ITEM_TYPE_IMMUTABLE, "A product's item type cannot change. Create a new product instead");
        }
        if (change.trackingMode() != null && change.trackingMode() != product.getTrackingMode()) {
            throw ApiException.conflict(TRACKING_MODE_IMMUTABLE,
                    "A product's tracking mode cannot change. Create a new product instead");
        }
        if (change.stockUom() != null && !change.stockUom().equals(stock.getCode())) {
            throw ApiException.conflict(STOCK_UOM_IMMUTABLE, "A product's stock unit cannot change. Create a new product instead");
        }
        requireAUse(change.saleable(), change.purchasable(), change.manufactured());
        if (!change.categoryId().equals(product.getCategoryId())) {
            lockCategory(change.categoryId());
        }
        if (change.brandId() != null && !change.brandId().equals(product.getBrandId())) {
            lockBrand(change.brandId());
        }
        Uom sales = transactingUnit(product, stock, change.salesUom(), "sales");
        Uom purchase = transactingUnit(product, stock, change.purchaseUom(), "purchase");

        Map<String, Object> before = product.snapshot();
        Product.Details details = new Product.Details(change.name().strip(), change.categoryId(), change.brandId(),
                sales.getId(), purchase.getId(), change.saleable(), change.purchasable(), change.manufactured());
        if (product.edit(details, actor, clock.instant())) {
            productChanged(product, "UPDATE", before, actor);
        }
        return view(product);
    }

    /** Leaves the variants' own flags as they are (interpretation 2); each variant's event shows both flags. */
    @Transactional
    public ProductView deactivate(UUID id, String ifMatch, UUID actor) {
        Product product = products.findForUpdate(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, product.getVersion());
        Map<String, Object> before = product.snapshot();
        if (product.setActive(false, actor, clock.instant())) {
            productChanged(product, "DEACTIVATE", before, actor);
        }
        return view(product);
    }

    /** Reactivates a product. Its category, and its brand when it has one, must be active. */
    @Transactional
    public ProductView activate(UUID id, String ifMatch, UUID actor) {
        Product product = products.findForUpdate(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, product.getVersion());
        if (!product.isActive()) {
            CategoryService.requireActive(categories.findForChildCreation(product.getCategoryId()).orElseThrow());
            if (product.getBrandId() != null) {
                BrandService.requireActive(brands.findForChildCreation(product.getBrandId()).orElseThrow());
            }
            Map<String, Object> before = product.snapshot();
            product.setActive(true, actor, clock.instant());
            productChanged(product, "ACTIVATE", before, actor);
        }
        return view(product);
    }

    /** Adds a dated conversion. Rows are never changed; a new factor is a new row with a later date. */
    @Transactional
    public UomConversion addConversion(UUID productId, String fromUom, String toUom, BigDecimal factor,
                                       LocalDate effectiveFrom, UUID actor) {
        Product product = find(productId);
        Uom from = uoms.activeByCode(fromUom);
        Uom to = uoms.activeByCode(toUom);
        if (from.getId().equals(to.getId())) {
            throw ApiException.unprocessable(CONVERSION_SAME_UNIT, "A conversion needs two different units");
        }
        LocalDate date = effectiveFrom != null ? effectiveFrom : BusinessCalendar.businessDate(clock.instant());
        if (conversions.existsByProductIdAndFromUomIdAndToUomIdAndEffectiveFrom(product.getId(), from.getId(), to.getId(), date)) {
            throw conversionExists(from, to, date);
        }
        UomConversion conversion = new UomConversion(UuidV7.generate(), product.getId(), from.getId(), to.getId(), factor,
                date, actor, clock.instant());
        UniqueKeys.translate(() -> conversions.saveAndFlush(conversion),
                Map.of("uk_uom_conversion", () -> conversionExists(from, to, date)));
        record(CONVERSION_ENTITY_TYPE, conversion.getId(), "CREATE", conversion.snapshot(), actor);
        return conversion;
    }

    public static ApiException notFound(UUID id) {
        return ApiException.notFound(NOT_FOUND, "No product " + id);
    }

    private Product find(UUID id) {
        return products.findById(id).orElseThrow(() -> notFound(id));
    }

    private ProductView view(Product product) {
        return new ProductView(product, variants.findByProductIdOrderBySkuCodeAsc(product.getId()),
                conversions.findByProductIdOrderByFromUomIdAscToUomIdAscEffectiveFromAsc(product.getId()), uoms.byId());
    }

    /** Flushes, audits, then writes one event per variant, read after the flush so none is missed. */
    private void productChanged(Product product, String action, Map<String, Object> before, UUID actor) {
        products.flush();
        record(ENTITY_TYPE, product.getId(), action, Changes.between(before, product.snapshot()), actor);
        events.changed(product, variants.findByProductIdOrderBySkuCodeAsc(product.getId()));
    }

    /** Shared lock on an active category for placing a product in it. */
    private Category lockCategory(UUID categoryId) {
        Category category = categories.findForChildCreation(categoryId)
                .orElseThrow(() -> ApiException.unprocessable(CATEGORY_NOT_FOUND, "No category " + categoryId));
        CategoryService.requireActive(category);
        return category;
    }

    private Brand lockBrand(UUID brandId) {
        Brand brand = brands.findForChildCreation(brandId)
                .orElseThrow(() -> ApiException.unprocessable(BRAND_NOT_FOUND, "No brand " + brandId));
        BrandService.requireActive(brand);
        return brand;
    }

    /**
     * Resolves a sales or purchase unit. A null code means the stock unit. A unit other than the stock unit
     * needs a conversion from it to the stock unit in effect on today's business date; that is checked only
     * when the unit is being set, so a stored unit is never re-checked.
     */
    private Uom transactingUnit(Product product, Uom stock, String code, String purpose) {
        if (code == null || code.equals(stock.getCode())) {
            return stock;
        }
        Uom unit = uoms.activeByCode(code);
        UUID current = product == null ? null : "sales".equals(purpose) ? product.getSalesUomId() : product.getPurchaseUomId();
        if (Objects.equals(current, unit.getId())) {
            return unit;
        }
        LocalDate today = BusinessCalendar.businessDate(clock.instant());
        if (product == null || !conversions.existsByProductIdAndFromUomIdAndToUomIdAndEffectiveFromLessThanEqual(
                product.getId(), unit.getId(), stock.getId(), today)) {
            throw ApiException.unprocessable(CONVERSION_MISSING, "The " + purpose + " unit " + unit.getCode()
                    + " needs a conversion to the stock unit " + stock.getCode() + " in effect today. Add the conversion first");
        }
        return unit;
    }

    private static void requireAUse(boolean saleable, boolean purchasable, boolean manufactured) {
        if (!CatalogRules.hasAUse(saleable, purchasable, manufactured)) {
            throw ApiException.unprocessable(NEEDS_A_USE, "A product must be saleable, purchasable or manufactured");
        }
    }

    private void record(String entityType, UUID id, String action, Map<String, Object> changes, UUID actor) {
        audit.record(AuditEntry.of(entityType, id, action, actor, changes, CorrelationId.current()));
    }

    private static ApiException codeTaken(String code) {
        return ApiException.conflict(CODE_TAKEN, "A product with code " + code + " already exists");
    }

    private static ApiException conversionExists(Uom from, Uom to, LocalDate date) {
        return ApiException.conflict(CONVERSION_EXISTS,
                "A conversion from " + from.getCode() + " to " + to.getCode() + " effective " + date + " already exists");
    }
}
