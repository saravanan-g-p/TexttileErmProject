package com.saravanan.erp.inventorysales.transfer;

import static com.saravanan.erp.platform.security.PermissionCatalog.INVENTORY_VIEW;
import static com.saravanan.erp.platform.security.PermissionCatalog.TRANSFER_DISPATCH;
import static com.saravanan.erp.platform.security.PermissionCatalog.TRANSFER_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.TRANSFER_RECEIVE;

import com.saravanan.erp.inventorysales.transfer.TransferService.Transfer;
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
@RequestMapping("/api/inventory-sales/v1/transfers")
public class TransferController {

    private static final String READ = "hasAnyAuthority('" + INVENTORY_VIEW + "', '" + TRANSFER_MANAGE + "', '" + TRANSFER_DISPATCH
            + "', '" + TRANSFER_RECEIVE + "')";

    public record LineBody(@NotNull UUID variantId,
                           @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    public record TransferRequest(@NotNull UUID fromLocationId, @NotNull UUID toLocationId, @Size(max = 500) String remarks,
                               @NotEmpty @Size(max = 300) List<@Valid @NotNull LineBody> lines) {
    }

    public record UnitBody(@NotNull UUID stockUnitId, @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    public record DispatchLineBody(@NotNull UUID lineId, @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal quantity,
                                   @Size(max = 500) List<@Valid @NotNull UnitBody> units) {
    }

    public record DispatchBody(@NotEmpty @Size(max = 300) List<@Valid @NotNull DispatchLineBody> lines) {
    }

    public record ReceiveUnitBody(@NotNull UUID stockUnitId, @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal receivedQuantity) {
    }

    public record ReceiveLineBody(@NotNull UUID lineId, @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal receivedQuantity,
                                  @Size(max = 500) List<@Valid @NotNull ReceiveUnitBody> units) {
    }

    public record ReceiveBody(@Size(max = 300) List<@Valid @NotNull ReceiveLineBody> lines) {
    }

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public PageResult<Transfer> list(@RequestParam(required = false) UUID locationId, @RequestParam(required = false) String status,
                                     @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.list(locationId, status, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public ResponseEntity<Transfer> get(@PathVariable UUID id) {
        Transfer transfer = service.get(id);
        if (!CurrentActor.canAccessLocation(transfer.fromLocationId())) {
            CurrentActor.requireLocation(transfer.toLocationId());
        }
        return ok(transfer);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + TRANSFER_MANAGE + "')")
    public ResponseEntity<Transfer> request(@Valid @RequestBody TransferRequest body) {
        if (!CurrentActor.canAccessLocation(body.fromLocationId())) {
            CurrentActor.requireLocation(body.toLocationId());
        }
        Transfer transfer = service.request(body.fromLocationId(), body.toLocationId(), body.remarks(),
                body.lines().stream().map(l -> new TransferService.LineRequest(l.variantId(), l.quantity())).toList(), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(transfer.version())).body(transfer);
    }

    @PostMapping("/{id}:dispatch")
    @PreAuthorize("hasAuthority('" + TRANSFER_DISPATCH + "')")
    public ResponseEntity<Transfer> dispatch(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                             @Valid @RequestBody DispatchBody body) {
        CurrentActor.requireLocation(service.get(id).fromLocationId());
        return ok(service.dispatch(id, ifMatch, body.lines().stream().map(l -> new TransferService.LineDispatch(l.lineId(), l.quantity(),
                l.units() == null ? List.of() : l.units().stream().map(u -> new TransferService.UnitDispatch(u.stockUnitId(), u.quantity())).toList()))
                .toList(), CurrentActor.id()));
    }

    @PostMapping("/{id}:receive")
    @PreAuthorize("hasAuthority('" + TRANSFER_RECEIVE + "')")
    public ResponseEntity<Transfer> receive(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                            @Valid @RequestBody(required = false) ReceiveBody body) {
        CurrentActor.requireLocation(service.get(id).toLocationId());
        List<ReceiveLineBody> lines = body == null || body.lines() == null ? List.of() : body.lines();
        return ok(service.receive(id, ifMatch, lines.stream().map(l -> new TransferService.LineReceipt(l.lineId(), l.receivedQuantity(),
                l.units() == null ? List.of() : l.units().stream().map(u -> new TransferService.UnitReceipt(u.stockUnitId(), u.receivedQuantity())).toList()))
                .toList(), CurrentActor.id()));
    }

    @PostMapping("/{id}:cancel")
    @PreAuthorize("hasAuthority('" + TRANSFER_MANAGE + "')")
    public ResponseEntity<Transfer> cancel(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        Transfer transfer = service.get(id);
        if (!CurrentActor.canAccessLocation(transfer.fromLocationId())) {
            CurrentActor.requireLocation(transfer.toLocationId());
        }
        return ok(service.cancel(id, ifMatch, CurrentActor.id()));
    }

    private static ResponseEntity<Transfer> ok(Transfer transfer) {
        return ResponseEntity.ok().eTag(EntityTags.of(transfer.version())).body(transfer);
    }
}
