package com.saravanan.erp.masterdata.catalog.category;

import com.saravanan.erp.masterdata.catalog.CatalogRules;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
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
import java.util.HashMap;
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
 * The category tree. Every write records one audit row. Categories publish no event (decision D7): the
 * variant event carries the category id and code, and codes never change.
 */
@Service
public class CategoryService {

    public static final String ENTITY_TYPE = "category";

    public static final String NOT_FOUND = "CATEGORY_NOT_FOUND";
    public static final String CODE_TAKEN = "CODE_TAKEN";
    public static final String INACTIVE = "CATEGORY_INACTIVE";
    public static final String CYCLE = "CATEGORY_CYCLE";
    public static final String TOO_DEEP = "CATEGORY_TOO_DEEP";
    public static final String HAS_ACTIVE_PRODUCTS = "HAS_ACTIVE_PRODUCTS";
    public static final String HAS_ACTIVE_CHILDREN = "HAS_ACTIVE_CHILDREN";

    private final CategoryRepository categories;
    private final ProductRepository products;
    private final AuditWriter audit;
    private final Clock clock;

    public CategoryService(CategoryRepository categories, ProductRepository products, AuditWriter audit, Clock clock) {
        this.categories = categories;
        this.products = products;
        this.audit = audit;
        this.clock = clock;
    }

    /** {@code topLevelOnly} lists categories without a parent; otherwise {@code parentId} filters when given. */
    public record CategoryFilter(boolean topLevelOnly, UUID parentId, Boolean active, String query) {
    }

    public record CategoryDetails(String name, UUID parentId, TrackingMode defaultTrackingMode, boolean returnsAllowed) {
    }

    /** A category with the chain from the root down to it, itself last. */
    public record CategoryWithPath(Category category, List<Category> path) {
    }

    @Transactional(readOnly = true)
    public Page<Category> search(CategoryFilter filter, int page, int size) {
        Specification<Category> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (filter.topLevelOnly()) {
                predicates.add(cb.isNull(root.get("parentId")));
            } else if (filter.parentId() != null) {
                predicates.add(cb.equal(root.get("parentId"), filter.parentId()));
            }
            if (filter.active() != null) {
                predicates.add(cb.equal(root.get("active"), filter.active()));
            }
            if (SearchPatterns.present(filter.query())) {
                predicates.add(SearchPatterns.codeOrNamePrefix(cb, root.get("code"), root.get("name"), filter.query()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return categories.findAll(specification, PageRequest.of(page, size, Sort.by("code")));
    }

    @Transactional(readOnly = true)
    public CategoryWithPath get(UUID id) {
        Category category = find(id);
        Map<UUID, Category> loaded = new HashMap<>();
        loaded.put(id, category);
        List<UUID> ancestry = CategoryTree.ancestry(id, current -> load(loaded, current).getParentId());
        List<Category> path = new ArrayList<>();
        for (int i = ancestry.size() - 1; i >= 0; i--) {
            path.add(loaded.get(ancestry.get(i)));
        }
        return new CategoryWithPath(category, path);
    }

    /** Creates a category. A parent must exist and be active, and the new level must not exceed the depth limit. */
    @Transactional
    public CategoryWithPath create(String code, CategoryDetails details, UUID actor) {
        if (categories.existsByCode(code)) {
            throw codeTaken(code);
        }
        if (details.parentId() != null) {
            Category parent = categories.findForChildCreation(details.parentId())
                    .orElseThrow(() -> ApiException.unprocessable(NOT_FOUND, "No category " + details.parentId()));
            requireActive(parent);
            requirePlacement(null, details.parentId(), 1, false);
        }
        Category category = new Category(UuidV7.generate(), code, details.name().strip(), details.parentId(),
                details.defaultTrackingMode(), details.returnsAllowed(), actor, clock.instant());
        UniqueKeys.translate(() -> categories.saveAndFlush(category), Map.of("uk_category_code", () -> codeTaken(code)));
        record(category, "CREATE", category.snapshot(), actor);
        return get(category.getId());
    }

    /**
     * Changes name, parent, default tracking mode or returns flag. A move is refused when it would create
     * a cycle or exceed five levels; an active category can only move under an active parent. Products keep
     * their category, so a move changes nothing else.
     */
    @Transactional
    public CategoryWithPath update(UUID id, String ifMatch, CategoryDetails details, UUID actor) {
        Category category = categories.findForStatusChange(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, category.getVersion());
        if (id.equals(details.parentId())) {
            throw ApiException.unprocessable(CYCLE, "A category cannot be its own parent");
        }
        boolean moves = !Objects.equals(category.getParentId(), details.parentId());
        if (moves && details.parentId() != null) {
            Category parent = categories.findForStatusChange(details.parentId())
                    .orElseThrow(() -> ApiException.unprocessable(NOT_FOUND, "No category " + details.parentId()));
            if (category.isActive()) {
                requireActive(parent);
            }
            requirePlacement(id, details.parentId(), subtreeLevels(id), true);
        }
        Map<String, Object> before = category.snapshot();
        if (category.edit(details.name().strip(), details.parentId(), details.defaultTrackingMode(),
                details.returnsAllowed(), actor, clock.instant())) {
            categories.flush();
            record(category, "UPDATE", Changes.between(before, category.snapshot()), actor);
        }
        return get(id);
    }

    /**
     * Refused while the category has active products or active child categories (interpretation 3). The
     * exclusive lock makes the checks safe against a concurrent product or child create, which hold a shared
     * lock on this row.
     */
    @Transactional
    public CategoryWithPath deactivate(UUID id, String ifMatch, UUID actor) {
        Category category = categories.findForStatusChange(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, category.getVersion());
        if (category.isActive()) {
            if (products.existsByCategoryIdAndActiveTrue(id)) {
                throw ApiException.conflict(HAS_ACTIVE_PRODUCTS, "Deactivate or move this category's products first");
            }
            if (categories.existsByParentIdAndActiveTrue(id)) {
                throw ApiException.conflict(HAS_ACTIVE_CHILDREN, "Deactivate this category's child categories first");
            }
            changeStatus(category, false, actor);
        }
        return get(id);
    }

    /** Reactivates a category. Its parent, if any, must be active. */
    @Transactional
    public CategoryWithPath activate(UUID id, String ifMatch, UUID actor) {
        Category category = categories.findForStatusChange(id).orElseThrow(() -> notFound(id));
        EntityTags.check(ifMatch, category.getVersion());
        if (!category.isActive()) {
            if (category.getParentId() != null) {
                requireActive(categories.findForChildCreation(category.getParentId()).orElseThrow());
            }
            changeStatus(category, true, actor);
        }
        return get(id);
    }

    /** Throws 409 CATEGORY_INACTIVE unless the category is active. Used by products as well. */
    public static void requireActive(Category category) {
        if (!category.isActive()) {
            throw ApiException.conflict(INACTIVE, "Category " + category.getCode() + " is inactive");
        }
    }

    public static ApiException notFound(UUID id) {
        return ApiException.notFound(NOT_FOUND, "No category " + id);
    }

    private void changeStatus(Category category, boolean active, UUID actor) {
        Map<String, Object> before = category.snapshot();
        category.setActive(active, actor, clock.instant());
        categories.flush();
        record(category, active ? "ACTIVATE" : "DEACTIVATE", Changes.between(before, category.snapshot()), actor);
    }

    /**
     * Walks the new parent's chain to the root and refuses cycles and excess depth. For a move, every
     * category on that chain is locked exclusively, so two concurrent moves cannot together form a cycle:
     * one waits for the other and then sees its result.
     */
    private void requirePlacement(UUID moved, UUID parentId, int subtreeLevels, boolean lockChain) {
        List<UUID> ancestry = CategoryTree.ancestry(parentId, current -> (lockChain
                ? categories.findForStatusChange(current)
                : categories.findForChildCreation(current)).orElseThrow().getParentId());
        CategoryTree.Violation violation = CategoryTree.check(moved, ancestry, subtreeLevels);
        if (violation == CategoryTree.Violation.CYCLE) {
            throw ApiException.unprocessable(CYCLE, "A category cannot move under itself or one of its descendants");
        }
        if (violation == CategoryTree.Violation.TOO_DEEP) {
            throw ApiException.unprocessable(TOO_DEEP,
                    "Categories are at most " + CatalogRules.MAX_CATEGORY_DEPTH + " levels deep");
        }
    }

    /** Levels in the subtree rooted at {@code id}, itself included. */
    private int subtreeLevels(UUID id) {
        int levels = 1;
        List<UUID> frontier = categories.findChildIds(List.of(id));
        while (!frontier.isEmpty()) {
            levels++;
            if (levels > CatalogRules.MAX_CATEGORY_DEPTH) {
                return levels;
            }
            frontier = categories.findChildIds(frontier);
        }
        return levels;
    }

    private Category find(UUID id) {
        return categories.findById(id).orElseThrow(() -> notFound(id));
    }

    private Category load(Map<UUID, Category> loaded, UUID id) {
        return loaded.computeIfAbsent(id, key -> categories.findById(key).orElseThrow());
    }

    private void record(Category category, String action, Map<String, Object> changes, UUID actor) {
        audit.record(AuditEntry.of(ENTITY_TYPE, category.getId(), action, actor, changes, CorrelationId.current()));
    }

    private static ApiException codeTaken(String code) {
        return ApiException.conflict(CODE_TAKEN, "A category with code " + code + " already exists");
    }
}
