package com.saravanan.erp.purchase.invoice;

import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_INVOICE_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_ORDER_APPROVE;

import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.invoice.InvoiceService.Invoice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
@RequestMapping("/api/purchase/v1/invoices")
@PreAuthorize("hasAuthority('" + PURCHASE_INVOICE_MANAGE + "')")
public class InvoiceController {

    public record LineBody(@NotNull UUID grnLineId,
                           @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity,
                           @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 4) BigDecimal unitPrice) {
    }

    public record InvoiceBody(@NotNull UUID vendorId, @NotNull UUID locationId, @NotBlank @Size(max = 50) String vendorInvoiceNo,
                              @NotNull LocalDate invoiceDate, @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal taxAmount,
                              @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal otherCharges,
                              @NotEmpty @Size(max = 300) List<@Valid @NotNull LineBody> lines) {

        InvoiceService.InvoiceInput input() {
            return new InvoiceService.InvoiceInput(vendorId, locationId, vendorInvoiceNo, invoiceDate, taxAmount, otherCharges,
                    lines.stream().map(l -> new InvoiceService.LineInput(l.grnLineId(), l.quantity(), l.unitPrice())).toList());
        }
    }

    public record PostBody(@Size(max = 500) String overrideReason) {
    }

    private final InvoiceService service;

    public InvoiceController(InvoiceService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<Invoice> list(@RequestParam(required = false) UUID vendorId, @RequestParam(required = false) String status,
                                    @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.list(vendorId, status, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/billable")
    public List<Map<String, Object>> billable(@RequestParam UUID vendorId) {
        return service.billable(vendorId);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Invoice> get(@PathVariable UUID id) {
        return ok(access(service.get(id)));
    }

    @PostMapping
    public ResponseEntity<Invoice> create(@Valid @RequestBody InvoiceBody body) {
        CurrentActor.requireLocation(body.locationId());
        Invoice invoice = service.create(body.input(), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(invoice.version())).body(invoice);
    }

    @PutMapping("/{id}")
    public ResponseEntity<Invoice> update(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                          @Valid @RequestBody InvoiceBody body) {
        access(service.get(id));
        CurrentActor.requireLocation(body.locationId());
        return ok(service.update(id, ifMatch, body.input(), CurrentActor.id()));
    }

    @PostMapping("/{id}:post")
    public ResponseEntity<Invoice> post(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                        @Valid @RequestBody(required = false) PostBody body) {
        access(service.get(id));
        return ok(service.post(id, ifMatch, CurrentActor.has(PURCHASE_ORDER_APPROVE), body == null ? null : body.overrideReason(),
                CurrentActor.id()));
    }

    @PostMapping("/{id}:cancel")
    public ResponseEntity<Invoice> cancel(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        access(service.get(id));
        return ok(service.cancel(id, ifMatch, CurrentActor.id()));
    }

    private static Invoice access(Invoice invoice) {
        CurrentActor.requireLocation(invoice.locationId());
        return invoice;
    }

    private static ResponseEntity<Invoice> ok(Invoice invoice) {
        return ResponseEntity.ok().eTag(EntityTags.of(invoice.version())).body(invoice);
    }
}
