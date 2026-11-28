package com.saravanan.erp.masterdata.catalog.brand;

import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_BRAND;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.BRAND_NAME_MAX;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.CODE_MESSAGE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.CODE_PATTERN;

import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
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
@RequestMapping("/api/master-data/v1/brands")
public class BrandController {

    private final BrandService service;

    public BrandController(BrandService service) {
        this.service = service;
    }

    public record CreateBrandRequest(
            @NotNull @Pattern(regexp = CODE_PATTERN, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = BRAND_NAME_MAX) String name,
            @NotNull Boolean ownLabel) {
    }

    public record UpdateBrandRequest(
            @NotBlank @Size(max = BRAND_NAME_MAX) String name,
            @NotNull Boolean ownLabel) {
    }

    public record BrandResponse(UUID id, String code, String name, boolean ownLabel, boolean active,
                                Instant createdAt, Instant updatedAt, int version) {

        static BrandResponse of(Brand brand) {
            return new BrandResponse(brand.getId(), brand.getCode(), brand.getName(), brand.isOwnLabel(), brand.isActive(),
                    brand.getCreatedAt(), brand.getUpdatedAt(), brand.getVersion());
        }
    }

    @GetMapping
    public PageResponse<BrandResponse> search(@RequestParam(required = false) Boolean active,
                                              @RequestParam(required = false) @Size(max = 50) String q,
                                              @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                              @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return PageResponse.of(service.search(active, q, page, size), BrandResponse::of);
    }

    @GetMapping("/{id}")
    public ResponseEntity<BrandResponse> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + MANAGE_BRAND + "')")
    public ResponseEntity<BrandResponse> create(@Valid @RequestBody CreateBrandRequest request) {
        Brand brand = service.create(request.code(), request.name(), request.ownLabel(), CurrentActor.id());
        return ResponseEntity.created(URI.create("/api/master-data/v1/brands/" + brand.getId()))
                .eTag(EntityTags.of(brand.getVersion())).body(BrandResponse.of(brand));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + MANAGE_BRAND + "')")
    public ResponseEntity<BrandResponse> update(@PathVariable UUID id,
                                                @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                @Valid @RequestBody UpdateBrandRequest request) {
        return ok(service.update(id, ifMatch, request.name(), request.ownLabel(), CurrentActor.id()));
    }

    @PostMapping("/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + MANAGE_BRAND + "')")
    public ResponseEntity<BrandResponse> deactivate(@PathVariable UUID id,
                                                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.deactivate(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:activate")
    @PreAuthorize("hasAuthority('" + MANAGE_BRAND + "')")
    public ResponseEntity<BrandResponse> activate(@PathVariable UUID id,
                                                  @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.activate(id, ifMatch, CurrentActor.id()));
    }

    private static ResponseEntity<BrandResponse> ok(Brand brand) {
        return ResponseEntity.ok().eTag(EntityTags.of(brand.getVersion())).body(BrandResponse.of(brand));
    }
}
