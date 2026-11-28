package com.saravanan.erp.masterdata.catalog.product;

import com.saravanan.erp.masterdata.catalog.CatalogRules;
import com.saravanan.erp.masterdata.support.Changes;
import com.saravanan.erp.masterdata.support.UniqueKeys;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Variants. Every change writes one audit row and one {@code catalog.variant.changed.v1} event per variant,
 * in the same transaction.
 */
@Service
public class VariantService {

    public static final String ENTITY_TYPE = "variant";

    public static final String NOT_FOUND = "VARIANT_NOT_FOUND";
    public static final String SKU_TAKEN = "SKU_TAKEN";
    public static final String SKU_TOO_LONG = "SKU_TOO_LONG";
    public static final String VARIANT_EXISTS = "VARIANT_EXISTS";
    public static final String VARIANT_LIMIT_REACHED = "VARIANT_LIMIT_REACHED";
    public static final String PRODUCT_INACTIVE = "PRODUCT_INACTIVE";

    private final VariantRepository variants;
    private final ProductRepository products;
    private final VariantEvents events;
    private final AuditWriter audit;
    private final Clock clock;

    public VariantService(VariantRepository variants, ProductRepository products, VariantEvents events, AuditWriter audit,
                          Clock clock) {
        this.variants = variants;
        this.products = products;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /** A new variant. Null size, colour or SKU mean none given; the SKU is then derived. */
    public record NewVariant(String sku, String sizeCode, String colourCode, BigDecimal mrp, Map<String, String> attributes) {
    }

    public record VariantFilter(UUID productId, String sku, Boolean active) {
    }

    @Transactional(readOnly = true)
    public Page<Variant> search(VariantFilter filter, int page, int size) {
        Specification<Variant> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (filter.productId() != null) {
                predicates.add(cb.equal(root.get("productId"), filter.productId()));
            }
            if (filter.sku() != null && !filter.sku().isBlank()) {
                predicates.add(cb.equal(root.get("skuCode"), filter.sku().strip()));
            }
            if (filter.active() != null) {
                predicates.add(cb.equal(root.get("active"), filter.active()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return variants.findAll(specification, PageRequest.of(page, size, Sort.by("skuCode")));
    }

    @Transactional(readOnly = true)
    public Variant get(UUID id) {
        return variants.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Adds variants to an existing product. The product must be active (interpretation 4). */
    @Transactional
    public List<Variant> add(UUID productId, List<NewVariant> requested, UUID actor) {
        Product product = products.findForUpdate(productId).orElseThrow(() -> ProductService.notFound(productId));
        if (!product.isActive()) {
            throw ApiException.conflict(PRODUCT_INACTIVE, "Product " + product.getCode() + " is inactive");
        }
        return create(product, requested, actor);
    }

    /**
     * Creates variants of {@code product}, which the caller has locked or just created, then writes their
     * audit rows and events. At most 500 variants per product (interpretation 7).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<Variant> create(Product product, List<NewVariant> requested, UUID actor) {
        if (requested.isEmpty()) {
            return List.of();
        }
        long existing = variants.countByProductId(product.getId());
        if (existing + requested.size() > CatalogRules.MAX_VARIANTS_PER_PRODUCT) {
            throw ApiException.conflict(VARIANT_LIMIT_REACHED,
                    "A product holds at most " + CatalogRules.MAX_VARIANTS_PER_PRODUCT + " variants");
        }
        Instant now = clock.instant();
        List<Variant> created = new ArrayList<>();
        Set<String> skus = new HashSet<>();
        Set<String> pairs = new HashSet<>();
        for (NewVariant request : requested) {
            String size = Objects.requireNonNullElse(request.sizeCode(), "");
            String colour = Objects.requireNonNullElse(request.colourCode(), "");
            String sku = request.sku() != null ? request.sku() : CatalogRules.deriveSku(product.getCode(), colour, size);
            if (sku.length() > CatalogRules.SKU_MAX) {
                throw ApiException.unprocessable(SKU_TOO_LONG, "The derived SKU " + sku + " is longer than "
                        + CatalogRules.SKU_MAX + " characters. Give the variant its own SKU");
            }
            if (!skus.add(sku) || variants.existsBySkuCode(sku)) {
                throw skuTaken(sku);
            }
            if (!pairs.add(size + "\u0000" + colour) || variants.existsByProductIdAndSizeCodeAndColourCode(product.getId(), size, colour)) {
                throw variantExists(product, size, colour);
            }
            created.add(new Variant(UuidV7.generate(), product.getId(), sku, size, colour, request.attributes(), request.mrp(),
                    actor, now));
        }
        UniqueKeys.translate(() -> variants.saveAllAndFlush(created), Map.of(
                "uk_variant_sku", () -> ApiException.conflict(SKU_TAKEN, "A variant with one of these SKUs already exists"),
                "uk_variant_product_size_colour", () -> ApiException.conflict(VARIANT_EXISTS,
                        "Product " + product.getCode() + " already has a variant with one of these sizes and colours")));
        for (Variant variant : created) {
            record(variant, "CREATE", variant.snapshot(), actor);
        }
        events.changed(product, created);
        return created;
    }

    /** Changes MRP and attributes. SKU, size and colour never change. */
    @Transactional
    public Variant update(UUID id, String ifMatch, BigDecimal mrp, Map<String, String> attributes, UUID actor) {
        Variant variant = get(id);
        EntityTags.check(ifMatch, variant.getVersion());
        Map<String, Object> before = variant.snapshot();
        if (variant.edit(mrp, attributes, actor, clock.instant())) {
            changed(variant, "UPDATE", before, actor);
        }
        return variant;
    }

    @Transactional
    public Variant setActive(UUID id, String ifMatch, boolean active, UUID actor) {
        Variant variant = get(id);
        EntityTags.check(ifMatch, variant.getVersion());
        Map<String, Object> before = variant.snapshot();
        if (variant.setActive(active, actor, clock.instant())) {
            changed(variant, active ? "ACTIVATE" : "DEACTIVATE", before, actor);
        }
        return variant;
    }

    private void changed(Variant variant, String action, Map<String, Object> before, UUID actor) {
        variants.flush();
        record(variant, action, Changes.between(before, variant.snapshot()), actor);
        events.changed(products.findById(variant.getProductId()).orElseThrow(), List.of(variant));
    }

    private void record(Variant variant, String action, Map<String, Object> changes, UUID actor) {
        audit.record(AuditEntry.of(ENTITY_TYPE, variant.getId(), action, actor, changes, CorrelationId.current()));
    }

    public static ApiException notFound(UUID id) {
        return ApiException.notFound(NOT_FOUND, "No variant " + id);
    }

    private static ApiException skuTaken(String sku) {
        return ApiException.conflict(SKU_TAKEN, "A variant with SKU " + sku + " already exists");
    }

    private static ApiException variantExists(Product product, String size, String colour) {
        return ApiException.conflict(VARIANT_EXISTS, "Product " + product.getCode() + " already has a variant with size '"
                + size + "' and colour '" + colour + "'");
    }
}
