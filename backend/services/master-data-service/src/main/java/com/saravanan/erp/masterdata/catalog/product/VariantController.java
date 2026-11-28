package com.saravanan.erp.masterdata.catalog.product;

import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_PRODUCT;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.SKU_MAX;

import com.saravanan.erp.masterdata.catalog.barcode.BarcodeRepository;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.UpdateVariantRequest;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.VariantResponse;
import com.saravanan.erp.masterdata.catalog.product.VariantService.VariantFilter;
import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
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
@RequestMapping("/api/master-data/v1/variants")
public class VariantController {

    private final VariantService variants;
    private final BarcodeRepository barcodes;

    public VariantController(VariantService variants, BarcodeRepository barcodes) {
        this.variants = variants;
        this.barcodes = barcodes;
    }

    /** {@code sku} is an exact match. */
    @GetMapping
    public PageResponse<VariantResponse> search(@RequestParam(required = false) UUID productId,
                                                @RequestParam(required = false) @Size(max = SKU_MAX) String sku,
                                                @RequestParam(required = false) Boolean active,
                                                @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                                @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return PageResponse.of(variants.search(new VariantFilter(productId, sku, active), page, size), VariantResponse::of);
    }

    /** One variant with all its barcodes, active and inactive. */
    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<VariantResponse> get(@PathVariable UUID id) {
        return ok(variants.get(id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<VariantResponse> update(@PathVariable UUID id,
                                                  @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                  @Valid @RequestBody UpdateVariantRequest request) {
        return ok(variants.update(id, ifMatch, request.mrp(), request.attributes(), CurrentActor.id()));
    }

    @PostMapping("/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<VariantResponse> deactivate(@PathVariable UUID id,
                                                      @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(variants.setActive(id, ifMatch, false, CurrentActor.id()));
    }

    @PostMapping("/{id}:activate")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<VariantResponse> activate(@PathVariable UUID id,
                                                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(variants.setActive(id, ifMatch, true, CurrentActor.id()));
    }

    private ResponseEntity<VariantResponse> ok(Variant variant) {
        return ResponseEntity.ok().eTag(EntityTags.of(variant.getVersion()))
                .body(VariantResponse.of(variant, barcodes.findByVariantIdOrderByCodeAsc(variant.getId())));
    }
}
