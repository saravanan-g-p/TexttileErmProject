package com.saravanan.erp.masterdata.support;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import java.util.Locale;

/** The {@code q} parameter of list endpoints: a prefix of the code or of the name, with LIKE wildcards taken literally. */
public final class SearchPatterns {

    private SearchPatterns() {
    }

    /** True when {@code query} has something to search for. */
    public static boolean present(String query) {
        return query != null && !query.isBlank();
    }

    public static Predicate codeOrNamePrefix(CriteriaBuilder cb, Expression<String> code, Expression<String> name, String query) {
        String prefix = escapeLike(query.strip());
        return cb.or(
                cb.like(code, prefix.toUpperCase(Locale.ROOT) + "%", '\\'),
                cb.like(name, prefix + "%", '\\'));
    }

    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
