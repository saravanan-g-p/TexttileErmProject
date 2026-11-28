package com.saravanan.erp.masterdata.catalog.barcode;

import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_BARCODE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.VENDOR_BARCODE_MESSAGE;
import static com.saravanan.erp.masterdata.catalog.CatalogRules.VENDOR_BARCODE_PATTERN;

import com.saravanan.erp.masterdata.catalog.barcode.BarcodeService.BarcodeLookup;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.VariantResponse;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BarcodeController {

    private static final String BASE = "/api/master-data/v1";

    private final BarcodeService service;

    public BarcodeController(BarcodeService service) {
        this.service = service;
    }

    /** VARIANT: send no code, one is issued. VENDOR: send the code printed on the supplier's label. */
    public record CreateBarcodeRequest(
            @NotNull BarcodeType barcodeType,
            @Pattern(regexp = VENDOR_BARCODE_PATTERN, message = VENDOR_BARCODE_MESSAGE) String code) {
    }

    public record ProductSummary(UUID id, String code, String name, boolean active) {
    }

    public record BarcodeResponse(UUID id, String code, BarcodeType barcodeType, boolean active, Instant createdAt,
                                  Instant updatedAt, int version, VariantResponse variant, ProductSummary product) {

        static BarcodeResponse of(BarcodeLookup lookup) {
            Barcode barcode = lookup.barcode();
            return new BarcodeResponse(barcode.getId(), barcode.getCode(), barcode.getBarcodeType(), barcode.isActive(),
                    barcode.getCreatedAt(), barcode.getUpdatedAt(), barcode.getVersion(), VariantResponse.of(lookup.variant()),
                    new ProductSummary(lookup.product().getId(), lookup.product().getCode(), lookup.product().getName(),
                            lookup.product().isActive()));
        }
    }

    @PostMapping(BASE + "/variants/{variantId}/barcodes")
    @PreAuthorize("hasAuthority('" + MANAGE_BARCODE + "')")
    public ResponseEntity<BarcodeResponse> add(@PathVariable UUID variantId, @Valid @RequestBody CreateBarcodeRequest request) {
        BarcodeLookup created = service.add(variantId, request.barcodeType(), request.code(), CurrentActor.id());
        return ResponseEntity.created(URI.create(BASE + "/barcodes/" + created.barcode().getCode()))
                .eTag(EntityTags.of(created.barcode().getVersion()))
                .body(BarcodeResponse.of(created));
    }

    /** Exact lookup, as a scanner sends it. Inactive codes are returned too, with active false. */
    @GetMapping(BASE + "/barcodes/{code}")
    public ResponseEntity<BarcodeResponse> get(@PathVariable String code) {
        return ok(service.lookup(code));
    }

    @PostMapping(BASE + "/barcodes/{code}:deactivate")
    @PreAuthorize("hasAuthority('" + MANAGE_BARCODE + "')")
    public ResponseEntity<BarcodeResponse> deactivate(@PathVariable String code,
                                                      @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(service.deactivate(code, ifMatch, CurrentActor.id()));
    }

    @PostMapping(BASE + "/barcodes/{code}:activate")
    @PreAuthorize("hasAuthority('" + MANAGE_BARCODE + "')")
    public ResponseEntity<BarcodeResponse> activate(@PathVariable String code) {
        return ok(service.activate(code));
    }

    private static ResponseEntity<BarcodeResponse> ok(BarcodeLookup lookup) {
        return ResponseEntity.ok().eTag(EntityTags.of(lookup.barcode().getVersion())).body(BarcodeResponse.of(lookup));
    }
}
