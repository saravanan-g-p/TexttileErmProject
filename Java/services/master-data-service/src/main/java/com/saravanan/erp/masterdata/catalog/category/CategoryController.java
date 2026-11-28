package com.saravanan.erp.masterdata.catalog.category;

import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_CATEGORY;

import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.masterdata.catalog.category.CategoryDtos.CategoryResponse;
import com.saravanan.erp.masterdata.catalog.category.CategoryDtos.CreateCategoryRequest;
import com.saravanan.erp.masterdata.catalog.category.CategoryDtos.UpdateCategoryRequest;
import com.saravanan.erp.masterdata.catalog.category.CategoryService.CategoryDetails;
import com.saravanan.erp.masterdata.catalog.category.CategoryService.CategoryFilter;
import com.saravanan.erp.masterdata.catalog.category.CategoryService.CategoryWithPath;
import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/master-data/v1/categories")
public class CategoryController {

    private static final String BASE = "/api/master-data/v1/categories/";

    private final CategoryService service;

    public CategoryController(CategoryService service) {
        this.service = service;
    }

    /** {@code parentId=root} lists the top level; a UUID lists that category's children; none lists all. */
    @GetMapping
    public PageResponse<CategoryResponse> search(@RequestParam(required = false) @Size(max = 36) String parentId,
                                                 @RequestParam(required = false) Boolean active,
                                                 @RequestParam(required = false) @Size(max = 50) String q,
                                                 @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                                 @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        boolean topLevel = "root".equals(parentId);
        UUID parent = topLevel || parentId == null ? null : parseParent(parentId);
        return PageResponse.of(service.search(new CategoryFilter(topLevel, parent, active, q), page, size), CategoryResponse::of);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CategoryResponse> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + MANAGE_CATEGORY + "')")
    public ResponseEntity<CategoryResponse> create(@Valid @RequestBody CreateCategoryRequest request) {
        CategoryWithPath created = service.create(request.code(), new CategoryDetails(request.name(), request.parentId(),
                request.defaultTrackingMode() == null ? TrackingMode.NONE : request.defaultTrackingMode(),
                request.returnsAllowed() == null || request.returnsAllowed()), CurrentActor.id());
        return ResponseEntity.created(URI.create(BASE + created.category().getId()))
                .eTag(EntityTags.of(created.category().getVersion()))
                .body(CategoryResponse.of(created));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + MANAGE_CATEGORY + "')")
    public ResponseEntity<CategoryResponse> update(@PathVariable UUID id,
                                                   @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                   @Valid @RequestBody UpdateCategoryRequest request) {
        return ok(service.update(id, ifMatch, new CategoryDetails(request.name(), request.parentId(),
                request.defaultTrackingMode(), request.returnsAllowed()), CurrentActor.id()));
    }

    @PostMapping("/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + MANAGE_CATEGORY + "')")
    public ResponseEntity<CategoryResponse> deactivate(@PathVariable UUID id,
                                                       @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.deactivate(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:activate")
    @PreAuthorize("hasAuthority('" + MANAGE_CATEGORY + "')")
    public ResponseEntity<CategoryResponse> activate(@PathVariable UUID id,
                                                     @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.activate(id, ifMatch, CurrentActor.id()));
    }

    private static UUID parseParent(String parentId) {
        try {
            return UUID.fromString(parentId);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "parentId must be a category id or 'root'");
        }
    }

    private static ResponseEntity<CategoryResponse> ok(CategoryWithPath withPath) {
        return ResponseEntity.ok().eTag(EntityTags.of(withPath.category().getVersion())).body(CategoryResponse.of(withPath));
    }
}
