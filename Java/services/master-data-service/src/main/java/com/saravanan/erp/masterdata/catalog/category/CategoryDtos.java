package com.saravanan.erp.masterdata.catalog.category;

import static com.saravanan.erp.masterdata.catalog.CatalogRules.CATEGORY_NAME_MAX;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.CODE_MESSAGE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.CODE_PATTERN;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.masterdata.catalog.category.CategoryService.CategoryWithPath;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request and response bodies for {@code /categories}. */
public final class CategoryDtos {

    private CategoryDtos() {
    }

    /** A missing default tracking mode is NONE; a missing returns flag is true, as in the table defaults. */
    public record CreateCategoryRequest(
            @NotNull @Pattern(regexp = CODE_PATTERN, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = CATEGORY_NAME_MAX) String name,
            UUID parentId,
            TrackingMode defaultTrackingMode,
            Boolean returnsAllowed) {
    }

    /** Replaces the editable fields. A null parent makes the category top level. */
    public record UpdateCategoryRequest(
            @NotBlank @Size(max = CATEGORY_NAME_MAX) String name,
            UUID parentId,
            @NotNull TrackingMode defaultTrackingMode,
            @NotNull Boolean returnsAllowed) {
    }

    public record PathEntry(UUID id, String code, String name) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CategoryResponse(
            UUID id,
            String code,
            String name,
            UUID parentId,
            TrackingMode defaultTrackingMode,
            boolean returnsAllowed,
            boolean active,
            Instant createdAt,
            Instant updatedAt,
            int version,
            List<PathEntry> path) {

        static CategoryResponse of(Category category) {
            return of(category, null);
        }

        static CategoryResponse of(CategoryWithPath withPath) {
            return of(withPath.category(), withPath.path().stream()
                    .map(entry -> new PathEntry(entry.getId(), entry.getCode(), entry.getName())).toList());
        }

        private static CategoryResponse of(Category category, List<PathEntry> path) {
            return new CategoryResponse(category.getId(), category.getCode(), category.getName(), category.getParentId(),
                    category.getDefaultTrackingMode(), category.isReturnsAllowed(), category.isActive(),
                    category.getCreatedAt(), category.getUpdatedAt(), category.getVersion(), path);
        }
    }
}
