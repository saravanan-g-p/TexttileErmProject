package com.saravanan.erp.masterdata.catalog.brand;

import com.saravanan.erp.masterdata.catalog.product.ProductRepository;
import com.saravanan.erp.masterdata.support.Changes;
import com.saravanan.erp.masterdata.support.SearchPatterns;
import com.saravanan.erp.masterdata.support.UniqueKeys;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Brands. Every write records one audit row; brands publish no event (decision D7). */
@Service
public class BrandService {

    public static final String ENTITY_TYPE = "brand";

    public static final String NOT_FOUND = "BRAND_NOT_FOUND";
    public static final String CODE_TAKEN = "CODE_TAKEN";
    public static final String INACTIVE = "BRAND_INACTIVE";
    public static final String HAS_ACTIVE_PRODUCTS = "HAS_ACTIVE_PRODUCTS";

    private final BrandRepository brands;
    private final ProductRepository products;
    private final AuditWriter audit;
    private final Clock clock;

    public BrandService(BrandRepository brands, ProductRepository products, AuditWriter audit, Clock clock) {
        this.brands = brands;
        this.products = products;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<Brand> search(Boolean active, String q, int page, int size) {
        Specification<Brand> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            if (SearchPatterns.present(q)) {
                predicates.add(SearchPatterns.codeOrNamePrefix(cb, root.get("code"), root.get("name"), q));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return brands.findAll(specification, PageRequest.of(page, size, Sort.by("code")));
    }

    @Transactional(readOnly = true)
    public Brand get(UUID id) {
        return brands.findById(id).orElseThrow(() -> notFound(id));
    }

    @Transactional
    public Brand create(String code, String name, boolean ownLabel, UUID actor) {
        if (brands.existsByCode(code)) {
            throw codeTaken(code);
        }
        Brand brand = new Brand(UuidV7.generate(), code, name.strip(), ownLabel, actor, clock.instant());
        UniqueKeys.translate(() -> brands.saveAndFlush(brand), Map.of("uk_brand_code", () -> codeTaken(code)));
        record(brand, "CREATE", brand.snapshot(), actor);
        return brand;
    }

    @Transactional
    public Brand update(UUID id, String ifMatch, String name, boolean ownLabel, UUID actor) {
        Brand brand = get(id);
        EntityTags.check(ifMatch, brand.getVersion());
        Map<String, Object> before = brand.snapshot();
        if (brand.edit(name.strip(), ownLabel, actor, clock.instant())) {
            brands.flush();
            record(brand, "UPDATE", Changes.between(before, brand.snapshot()), actor);
        }
        return brand;
    }

    /** Refused while the brand has active products (interpretation 3). */
    @Transactional
    public Brand deactivate(UUID id, String ifMatch, UUID actor) {
        Brand brand = brands.findForStatusChange(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, brand.getVersion());
        if (!brand.isActive()) {
            return brand;
        }
        if (products.existsByBrandIdAndActiveTrue(id)) {
            throw ApiException.conflict(HAS_ACTIVE_PRODUCTS, "Deactivate this brand's products or change their brand first");
        }
        return changeStatus(brand, false, actor);
    }

    @Transactional
    public Brand activate(UUID id, String ifMatch, UUID actor) {
        Brand brand = brands.findForStatusChange(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, brand.getVersion());
        return brand.isActive() ? brand : changeStatus(brand, true, actor);
    }

    /** Throws 409 BRAND_INACTIVE unless the brand is active. */
    public static void requireActive(Brand brand) {
        if (!brand.isActive()) {
            throw ApiException.conflict(INACTIVE, "Brand " + brand.getCode() + " is inactive");
        }
    }

    private Brand changeStatus(Brand brand, boolean active, UUID actor) {
        Map<String, Object> before = brand.snapshot();
        brand.setActive(active, actor, clock.instant());
        brands.flush();
        record(brand, active ? "ACTIVATE" : "DEACTIVATE", Changes.between(before, brand.snapshot()), actor);
        return brand;
    }

    private void record(Brand brand, String action, Map<String, Object> changes, UUID actor) {
        audit.record(AuditEntry.of(ENTITY_TYPE, brand.getId(), action, actor, changes, CorrelationId.current()));
    }

    static ApiException notFound(UUID id) {
        return ApiException.notFound(NOT_FOUND, "No brand " + id);
    }

    private static ApiException codeTaken(String code) {
        return ApiException.conflict(CODE_TAKEN, "A brand with code " + code + " already exists");
    }
}
