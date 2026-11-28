package com.saravanan.erp.platform.web;

import java.util.List;

/**
 * One page of a list endpoint, in the shape every ERP list returns ({@code items}, {@code page}, {@code size},
 * {@code totalItems}, {@code totalPages}). Pages are numbered from 0.
 */
public record PageResult<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

    public PageResult {
        items = List.copyOf(items);
    }

    public static <T> PageResult<T> of(List<T> items, int page, int size, long totalItems) {
        int pages = size <= 0 ? 0 : (int) ((totalItems + size - 1) / size);
        return new PageResult<>(items, page, size, totalItems, pages);
    }

    /** Clamps a requested page size to 1..200 so a client cannot ask for an unbounded list. */
    public static int size(Integer requested, int fallback) {
        if (requested == null) {
            return fallback;
        }
        return Math.max(1, Math.min(200, requested));
    }

    public static int page(Integer requested) {
        return requested == null ? 0 : Math.max(0, requested);
    }
}
