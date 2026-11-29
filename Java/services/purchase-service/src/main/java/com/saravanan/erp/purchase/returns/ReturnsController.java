package com.saravanan.erp.purchase.returns;

import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_INVOICE_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.PURCHASE_RETURN_MANAGE;

import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.grn.GrnService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/purchase/v1")
public class ReturnsController {

    private static final String READ = "hasAnyAuthority('" + PURCHASE_RETURN_MANAGE + "', '" + PURCHASE_INVOICE_MANAGE + "')";

    public record ReturnLineBody(@NotNull UUID grnLineId, @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3)
                                 BigDecimal quantity, UUID grnUnitId) {
    }

    public record ReturnBody(@NotNull UUID grnId, @NotBlank @Size(max = 200) String reason,
                             @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal taxAmount,
                             @NotEmpty @Size(max = 300) List<@Valid @NotNull ReturnLineBody> lines) {
    }

    public record DebitNoteBody(@NotNull UUID vendorId, @NotNull UUID locationId,
                                @NotNull @Pattern(regexp = "PRICE_DIFFERENCE|SHORTAGE|DAMAGED_GOODS|OTHER") String reasonCode,
                                UUID invoiceId,
                                @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal amount,
                                @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal taxAmount,
                                @NotBlank @Size(max = 500) String remarks) {
    }

    private final PurchaseReturnService returns;
    private final DebitNoteService debitNotes;
    private final GrnService grns;

    public ReturnsController(PurchaseReturnService returns, DebitNoteService debitNotes, GrnService grns) {
        this.returns = returns;
        this.debitNotes = debitNotes;
        this.grns = grns;
    }

    @PostMapping("/purchase-returns")
    @PreAuthorize("hasAuthority('" + PURCHASE_RETURN_MANAGE + "')")
    public ResponseEntity<PurchaseReturnService.PurchaseReturn> createReturn(@Valid @RequestBody ReturnBody body) {
        CurrentActor.requireLocation(grns.get(body.grnId()).locationId());
        var created = returns.create(new PurchaseReturnService.ReturnInput(body.grnId(), body.reason(), body.taxAmount(),
                body.lines().stream().map(l -> new PurchaseReturnService.LineInput(l.grnLineId(), l.quantity(), l.grnUnitId())).toList()),
                CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/purchase-returns")
    @PreAuthorize(READ)
    public PageResult<PurchaseReturnService.PurchaseReturn> returns(@RequestParam(required = false) UUID vendorId,
                                                                    @RequestParam(required = false) Integer page,
                                                                    @RequestParam(required = false) Integer size) {
        return returns.list(vendorId, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/purchase-returns/{id}")
    @PreAuthorize(READ)
    public PurchaseReturnService.PurchaseReturn getReturn(@PathVariable UUID id) {
        var found = returns.get(id);
        CurrentActor.requireLocation(found.locationId());
        return found;
    }

    @PostMapping("/debit-notes")
    @PreAuthorize("hasAuthority('" + PURCHASE_INVOICE_MANAGE + "')")
    public ResponseEntity<DebitNoteService.DebitNote> createDebitNote(@Valid @RequestBody DebitNoteBody body) {
        CurrentActor.requireLocation(body.locationId());
        if (body.amount().signum() == 0 && (body.taxAmount() == null || body.taxAmount().signum() == 0)) {
            throw ApiException.unprocessable(DebitNoteService.ZERO_TOTAL, "A debit note needs an amount");
        }
        var created = debitNotes.issue(body.vendorId(), body.locationId(), body.reasonCode(), null, body.invoiceId(), body.amount(),
                body.taxAmount(), body.remarks(), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/debit-notes")
    @PreAuthorize(READ)
    public PageResult<DebitNoteService.DebitNote> debitNotes(@RequestParam(required = false) UUID vendorId,
                                                             @RequestParam(required = false) Integer page,
                                                             @RequestParam(required = false) Integer size) {
        return debitNotes.list(vendorId, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/debit-notes/{id}")
    @PreAuthorize(READ)
    public DebitNoteService.DebitNote getDebitNote(@PathVariable UUID id) {
        var found = debitNotes.get(id);
        CurrentActor.requireLocation(found.locationId());
        return found;
    }
}
