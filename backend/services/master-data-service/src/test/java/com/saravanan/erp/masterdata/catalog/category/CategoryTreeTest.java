package com.saravanan.erp.masterdata.catalog.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CategoryTreeTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();
    private final UUID d = UUID.randomUUID();
    private final UUID e = UUID.randomUUID();
    private final Map<UUID, UUID> parents = new HashMap<>();

    /** a > b > c > d > e, five levels. */
    private void chain() {
        parents.put(b, a);
        parents.put(c, b);
        parents.put(d, c);
        parents.put(e, d);
    }

    @Test
    void ancestryRunsFromTheCategoryToTheRoot() {
        chain();
        assertThat(CategoryTree.ancestry(e, parents::get)).containsExactly(e, d, c, b, a);
        assertThat(CategoryTree.ancestry(a, parents::get)).containsExactly(a);
    }

    @Test
    void refusesMovingACategoryUnderItselfOrADescendant() {
        chain();
        assertThat(CategoryTree.check(b, CategoryTree.ancestry(d, parents::get), 1)).isEqualTo(CategoryTree.Violation.CYCLE);
        assertThat(CategoryTree.check(b, CategoryTree.ancestry(b, parents::get), 1)).isEqualTo(CategoryTree.Violation.CYCLE);
    }

    @Test
    void allowsFiveLevelsAndRefusesSix() {
        chain();
        // A new leaf under d is level 5; under e it would be level 6.
        assertThat(CategoryTree.check(null, CategoryTree.ancestry(d, parents::get), 1)).isNull();
        assertThat(CategoryTree.check(null, CategoryTree.ancestry(e, parents::get), 1)).isEqualTo(CategoryTree.Violation.TOO_DEEP);
        // A two-level subtree moved under c ends at level 5; under d at level 6.
        UUID moved = UUID.randomUUID();
        assertThat(CategoryTree.check(moved, CategoryTree.ancestry(c, parents::get), 2)).isNull();
        assertThat(CategoryTree.check(moved, CategoryTree.ancestry(d, parents::get), 2)).isEqualTo(CategoryTree.Violation.TOO_DEEP);
        assertThat(CategoryTree.check(moved, List.of(), 5)).isNull();
    }

    @Test
    void detectsACorruptStoredTree() {
        parents.put(a, b);
        parents.put(b, a);
        assertThatThrownBy(() -> CategoryTree.ancestry(a, parents::get)).isInstanceOf(IllegalStateException.class);
    }
}
