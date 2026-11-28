package com.saravanan.erp.purchase.order;

import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_GRN_POST;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_INVOICE_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_ORDER_APPROVE;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_ORDER_MANAGE;

import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.order.PurchaseOrderService.Order;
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
@RequestMapping("/api/purchase/v1/purchase-orders")
public class PurchaseOrderController {

    private static final String READ = "hasAnyAuthority('" + PURCHASE_ORDER_MANAGE + "', '" + PURCHASE_ORDER_APPROVE + "', '"
            + PURCHASE_GRN_POST + "', '" + PURCHASE_INVOICE_MANAGE + "')";

    public record LineBody(@NotNull UUID variantId,
                           @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity,
                           @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 4) BigDecimal unitPrice) {
    }

    public record OrderBody(@NotNull UUID vendorId, @NotNull UUID locationId, LocalDate orderDate, LocalDate expectedDate,
                            @Size(max = 500) String remarks, @NotEmpty @Size(max = 300) List<@Valid @NotNull LineBody> lines) {

        PurchaseOrderService.OrderInput input() {
            return new PurchaseOrderService.OrderInput(vendorId, locationId, orderDate, expectedDate, remarks,
                    lines.stream().map(l -> new PurchaseOrderService.LineInput(l.variantId(), l.quantity(), l.unitPrice())).toList());
        }
    }

    public record ReasonBody(@Size(max = 500) String reason) {
    }

    private final PurchaseOrderService service;

    public PurchaseOrderController(PurchaseOrderService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public PageResult<Order> list(@RequestParam(required = false) UUID vendorId, @RequestParam(required = false) UUID locationId,
                                  @RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                  @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.list(vendorId, locationId, status, q, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public ResponseEntity<Order> get(@PathVariable UUID id) {
        return ok(access(service.get(id)));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + PURCHASE_ORDER_MANAGE + "')")
    public ResponseEntity<Order> create(@Valid @RequestBody OrderBody body) {
        CurrentActor.requireLocation(body.locationId());
        Order order = service.create(body.input(), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(order.version())).body(order);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + PURCHASE_ORDER_MANAGE + "')")
    public ResponseEntity<Order> update(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                        @Valid @RequestBody OrderBody body) {
        access(service.get(id));
        CurrentActor.requireLocation(body.locationId());
        return ok(service.update(id, ifMatch, body.input(), CurrentActor.id()));
    }

    @PostMapping("/{id}:submit")
    @PreAuthorize("hasAuthority('" + PURCHASE_ORDER_MANAGE + "')")
    public ResponseEntity<Order> submit(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.submit(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:reopen")
    @PreAuthorize("hasAnyAuthority('" + PURCHASE_ORDER_MANAGE + "', '" + PURCHASE_ORDER_APPROVE + "')")
    public ResponseEntity<Order> reopen(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.reopen(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:approve")
    @PreAuthorize("hasAuthority('" + PURCHASE_ORDER_APPROVE + "')")
    public ResponseEntity<Order> approve(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.approve(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:cancel")
    @PreAuthorize("hasAnyAuthority('" + PURCHASE_ORDER_MANAGE + "', '" + PURCHASE_ORDER_APPROVE + "')")
    public ResponseEntity<Order> cancel(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                        @Valid @RequestBody(required = false) ReasonBody body) {
        access(service.get(id));
        return ok(service.cancel(id, ifMatch, body == null ? null : body.reason(), CurrentActor.id()));
    }

    @PostMapping("/{id}:close")
    @PreAuthorize("hasAuthority('" + PURCHASE_ORDER_APPROVE + "')")
    public ResponseEntity<Order> close(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                       @Valid @RequestBody(required = false) ReasonBody body) {
        access(service.get(id));
        return ok(service.close(id, ifMatch, body == null ? null : body.reason(), CurrentActor.id()));
    }

    private static Order access(Order order) {
        CurrentActor.requireLocation(order.locationId());
        return order;
    }

    private static ResponseEntity<Order> ok(Order order) {
        return ResponseEntity.ok().eTag(EntityTags.of(order.version())).body(order);
    }
}
