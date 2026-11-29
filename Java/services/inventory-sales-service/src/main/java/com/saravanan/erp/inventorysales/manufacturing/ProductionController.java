package com.saravanan.erp.inventorysales.manufacturing;

import static com.saravanan.erp.platform.security.PermissionCatalog.INVENTORY_VIEW;
import static com.saravanan.erp.platform.security.PermissionCatalog.MFG_ORDER_COMPLETE;
import static com.saravanan.erp.platform.security.PermissionCatalog.MFG_ORDER_MANAGE;

import com.saravanan.erp.inventorysales.manufacturing.ProductionService.Order;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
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
@RequestMapping("/api/inventory-sales/v1/production-orders")
public class ProductionController {

    private static final String READ = "hasAnyAuthority('" + MFG_ORDER_MANAGE + "', '" + MFG_ORDER_COMPLETE + "', '" + INVENTORY_VIEW + "')";

    public record ComponentBody(@NotNull UUID variantId,
                                @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    public record OrderBody(@NotNull UUID locationId, @NotNull UUID outputVariantId,
                            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal plannedQuantity,
                            @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 4) BigDecimal pieceRate, @Size(max = 500) String remarks,
                            @NotEmpty @Size(max = 100) List<@Valid @NotNull ComponentBody> components) {
    }

    public record IssueLineBody(@NotNull UUID componentId, UUID stockUnitId,
                                @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    public record IssueBody(@NotEmpty @Size(max = 200) List<@Valid @NotNull IssueLineBody> lines) {
    }

    public record CompleteBody(@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    private final ProductionService service;

    public ProductionController(ProductionService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public PageResult<Order> list(@RequestParam(required = false) UUID locationId, @RequestParam(required = false) String status,
                                  @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.list(locationId, status, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public ResponseEntity<Order> get(@PathVariable UUID id) {
        return ok(access(service.get(id)));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + MFG_ORDER_MANAGE + "')")
    public ResponseEntity<Order> create(@Valid @RequestBody OrderBody body) {
        CurrentActor.requireLocation(body.locationId());
        Order order = service.create(new ProductionService.OrderInput(body.locationId(), body.outputVariantId(), body.plannedQuantity(),
                body.pieceRate(), body.remarks(), body.components().stream().map(c -> new ProductionService.ComponentInput(c.variantId(), c.quantity()))
                .toList()), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(order.version())).body(order);
    }

    @PostMapping("/{id}:release")
    @PreAuthorize("hasAuthority('" + MFG_ORDER_MANAGE + "')")
    public ResponseEntity<Order> release(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.release(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:cancel")
    @PreAuthorize("hasAuthority('" + MFG_ORDER_MANAGE + "')")
    public ResponseEntity<Order> cancel(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.cancel(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:issue")
    @PreAuthorize("hasAuthority('" + MFG_ORDER_COMPLETE + "')")
    public ResponseEntity<Order> issue(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                       @Valid @RequestBody IssueBody body) {
        access(service.get(id));
        return ok(service.issue(id, ifMatch, body.lines().stream().map(l -> new ProductionService.IssueLine(l.componentId(), l.stockUnitId(),
                l.quantity())).toList(), CurrentActor.id()));
    }

    @PostMapping("/{id}:complete")
    @PreAuthorize("hasAuthority('" + MFG_ORDER_COMPLETE + "')")
    public ResponseEntity<Order> complete(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                          @Valid @RequestBody CompleteBody body) {
        access(service.get(id));
        return ok(service.complete(id, ifMatch, body.quantity(), CurrentActor.id()));
    }

    private static Order access(Order order) {
        CurrentActor.requireLocation(order.locationId());
        return order;
    }

    private static ResponseEntity<Order> ok(Order order) {
        return ResponseEntity.ok().eTag(EntityTags.of(order.version())).body(order);
    }
}
