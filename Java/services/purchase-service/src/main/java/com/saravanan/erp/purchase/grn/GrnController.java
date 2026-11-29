package com.saravanan.erp.purchase.grn;

import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_GRN_POST;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_INVOICE_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_ORDER_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_QC_RECORD;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_RETURN_MANAGE;

import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.grn.GrnService.Grn;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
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
@RequestMapping("/api/purchase/v1/grns")
public class GrnController {

    private static final String READ = "hasAnyAuthority('" + PURCHASE_GRN_POST + "', '" + PURCHASE_QC_RECORD + "', '"
            + PURCHASE_ORDER_MANAGE + "', '" + PURCHASE_INVOICE_MANAGE + "', '" + PURCHASE_RETURN_MANAGE + "')";

    public record UnitBody(@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity,
                           @Size(max = 40) String lotNumber) {
    }

    public record LineBody(UUID orderLineId, @NotNull UUID variantId,
                           @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity,
                           @DecimalMin("0") @Digits(integer = 12, fraction = 4) BigDecimal unitPrice,
                           @Size(max = 500) List<@Valid @NotNull UnitBody> units) {
    }

    public record GrnBody(UUID orderId, UUID vendorId, @NotNull UUID locationId, @Size(max = 50) String vendorDocumentNo,
                          LocalDate vendorDocumentDate, LocalDate receivedDate,
                          @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal freight,
                          @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal otherCharges,
                          @Size(max = 500) String remarks, @NotEmpty @Size(max = 300) List<@Valid @NotNull LineBody> lines) {

        GrnService.GrnInput input() {
            return new GrnService.GrnInput(orderId, vendorId, locationId, vendorDocumentNo, vendorDocumentDate, receivedDate, freight,
                    otherCharges, remarks, lines.stream().map(l -> new GrnService.LineInput(l.orderLineId(), l.variantId(), l.quantity(),
                    l.unitPrice(), l.units() == null ? List.of() : l.units().stream()
                    .map(u -> new GrnService.UnitInput(u.quantity(), u.lotNumber())).toList())).toList());
        }
    }

    public record QcLineBody(@NotNull UUID lineId, @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal rejectedQuantity,
                             @Size(max = 200) String rejectionReason, List<@NotNull UUID> rejectedUnitIds) {
    }

    public record QcBody(@NotNull @Size(max = 300) List<@Valid @NotNull QcLineBody> lines) {
    }

    private final GrnService service;

    public GrnController(GrnService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public PageResult<Grn> list(@RequestParam(required = false) UUID vendorId, @RequestParam(required = false) UUID locationId,
                                @RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.list(vendorId, locationId, status, q, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public ResponseEntity<Grn> get(@PathVariable UUID id) {
        return ok(access(service.get(id)));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + PURCHASE_GRN_POST + "')")
    public ResponseEntity<Grn> create(@Valid @RequestBody GrnBody body) {
        CurrentActor.requireLocation(body.locationId());
        Grn grn = service.create(body.input(), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(grn.version())).body(grn);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + PURCHASE_GRN_POST + "')")
    public ResponseEntity<Grn> update(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                      @Valid @RequestBody GrnBody body) {
        access(service.get(id));
        CurrentActor.requireLocation(body.locationId());
        return ok(service.update(id, ifMatch, body.input(), CurrentActor.id()));
    }

    @PostMapping("/{id}:record-qc")
    @PreAuthorize("hasAuthority('" + PURCHASE_QC_RECORD + "')")
    public ResponseEntity<Grn> qc(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                  @Valid @RequestBody QcBody body) {
        access(service.get(id));
        return ok(service.recordQc(id, ifMatch, body.lines().stream().map(l -> new GrnService.QcLine(l.lineId(), l.rejectedQuantity(),
                l.rejectionReason(), l.rejectedUnitIds())).toList(), CurrentActor.id()));
    }

    @PostMapping("/{id}:post")
    @PreAuthorize("hasAuthority('" + PURCHASE_GRN_POST + "')")
    public ResponseEntity<Grn> post(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.post(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:cancel")
    @PreAuthorize("hasAuthority('" + PURCHASE_GRN_POST + "')")
    public ResponseEntity<Grn> cancel(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.cancel(id, ifMatch, CurrentActor.id()));
    }

    private static Grn access(Grn grn) {
        CurrentActor.requireLocation(grn.locationId());
        return grn;
    }

    private static ResponseEntity<Grn> ok(Grn grn) {
        return ResponseEntity.ok().eTag(EntityTags.of(grn.version())).body(grn);
    }
}
