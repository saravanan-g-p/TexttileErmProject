package com.saravanan.erp.masterdata.catalog.category;

import com.saravanan.erp.masterdata.catalog.CatalogRules;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Cycle and depth rules for the category tree (interpretation 5), kept free of persistence so they can be
 * tested on their own. Depth counts levels: a top-level category is at depth 1.
 */
public final class CategoryTree {

    private CategoryTree() {
    }

    /** Why a placement is refused, or null when it is allowed. */
    public enum Violation {
        CYCLE,
        TOO_DEEP
    }

    /**
     * The chain from {@code start} up to the root, {@code start} first. {@code parentOf} returns a category's
     * parent id, or null at the root.
     *
     * @throws IllegalStateException when the stored tree already holds a cycle or more levels than allowed
     */
    public static List<UUID> ancestry(UUID start, Function<UUID, UUID> parentOf) {
        List<UUID> chain = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (UUID current = start; current != null; current = parentOf.apply(current)) {
            if (!seen.add(current) || chain.size() >= CatalogRules.MAX_CATEGORY_DEPTH) {
                throw new IllegalStateException("Category tree is corrupt above " + start);
            }
            chain.add(current);
        }
        return Collections.unmodifiableList(chain);
    }

    /**
     * Checks placing {@code moved} (or a new category, when {@code moved} is null) under the parent whose
     * ancestry is {@code parentAncestry}, given the number of levels in the moved category's subtree
     * (1 for a leaf or a new category).
     */
    public static Violation check(UUID moved, List<UUID> parentAncestry, int subtreeLevels) {
        if (moved != null && parentAncestry.contains(moved)) {
            return Violation.CYCLE;
        }
        if (parentAncestry.size() + subtreeLevels > CatalogRules.MAX_CATEGORY_DEPTH) {
            return Violation.TOO_DEEP;
        }
        return null;
    }
}
