package com.saravanan.erp.inventorysales.adjustment;

import static com.saravanan.erp.platform.security.PermissionCatalog.INVENTORY_ADJUST;
import static com.saravanan.erp.platform.security.PermissionCatalog.INVENTORY_ADJUST_APPROVE;
import static com.saravanan.erp.platform.security.PermissionCatalog.INVENTORY_VIEW;

import com.saravanan.erp.inventorysales.adjustment.AdjustmentService.Adjustment;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/inventory-sales/v1/stock-adjustments")
public class AdjustmentController {

    public record LineBody(@NotNull UUID variantId, UUID stockUnitId,
                           @NotNull @Digits(integer = 12, fraction = 3) BigDecimal quantity,
                           @DecimalMin("0") @Digits(integer = 12, fraction = 4) BigDecimal unitCost,
                           @Size(max = 40) String lotNumber) {
    }

    public record CreateBody(@NotNull UUID locationId,
                             @NotNull @Pattern(regexp = "OPENING_STOCK|COUNT_DIFFERENCE|DAMAGE|THEFT|FOUND|OTHER") String reasonCode,
                             @Size(max = 500) String remarks,
                             @NotEmpty @Size(max = 500) List<@Valid @NotNull LineBody> lines) {
    }

    public record RejectBody(@Size(max = 500) String remarks) {
    }

    private final AdjustmentService service;

    public AdjustmentController(AdjustmentService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + INVENTORY_ADJUST + "')")
    public ResponseEntity<Adjustment> create(@Valid @RequestBody CreateBody body) {
        CurrentActor.requireLocation(siteOf(body.locationId()));
        for (LineBody line : body.lines()) {
            if (line.quantity().signum() == 0) {
                throw com.saravanan.erp.platform.web.ApiException.unprocessable("ADJUSTMENT_ZERO_QUANTITY", "A line quantity cannot be zero");
            }
        }
        Adjustment created = service.create(new AdjustmentService.CreateRequest(body.locationId(), body.reasonCode(), body.remarks(),
                body.lines().stream().map(l -> new AdjustmentService.LineRequest(l.variantId(), l.stockUnitId(), l.quantity(),
                        l.unitCost(), l.lotNumber())).toList()), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(created.version())).body(created);
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('" + INVENTORY_VIEW + "', '" + INVENTORY_ADJUST + "', '" + INVENTORY_ADJUST_APPROVE + "')")
    public PageResult<Adjustment> list(@RequestParam(required = false) UUID locationId, @RequestParam(required = false) String status,
                                       @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.list(locationId, status, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('" + INVENTORY_VIEW + "', '" + INVENTORY_ADJUST + "', '" + INVENTORY_ADJUST_APPROVE + "')")
    public ResponseEntity<Adjustment> get(@PathVariable UUID id) {
        Adjustment adjustment = service.get(id);
        CurrentActor.requireLocation(siteOf(adjustment.locationId()));
        return ResponseEntity.ok().eTag(EntityTags.of(adjustment.version())).body(adjustment);
    }

    @PostMapping("/{id}:approve")
    @PreAuthorize("hasAuthority('" + INVENTORY_ADJUST_APPROVE + "')")
    public ResponseEntity<Adjustment> approve(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        CurrentActor.requireLocation(siteOf(service.get(id).locationId()));
        Adjustment posted = service.approve(id, ifMatch, CurrentActor.id());
        return ResponseEntity.ok().eTag(EntityTags.of(posted.version())).body(posted);
    }

    @PostMapping("/{id}:reject")
    @PreAuthorize("hasAuthority('" + INVENTORY_ADJUST_APPROVE + "')")
    public ResponseEntity<Adjustment> reject(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                             @Valid @RequestBody(required = false) RejectBody body) {
        CurrentActor.requireLocation(siteOf(service.get(id).locationId()));
        Adjustment rejected = service.reject(id, ifMatch, body == null ? null : body.remarks(), CurrentActor.id());
        return ResponseEntity.ok().eTag(EntityTags.of(rejected.version())).body(rejected);
    }

    private UUID siteOf(UUID locationId) {
        return service.siteOf(locationId);
    }
}
