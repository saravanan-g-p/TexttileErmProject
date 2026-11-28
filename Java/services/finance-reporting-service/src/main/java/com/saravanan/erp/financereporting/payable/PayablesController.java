package com.saravanan.erp.financereporting.payable;

import static com.saravanan.erp.platform.security.PermissionCatalog.FINANCE_PAYMENT_RECORD;
import static com.saravanan.erp.platform.security.PermissionCatalog.FINANCE_VIEW;

import com.saravanan.erp.financereporting.payable.VendorPaymentService.Payment;
import com.saravanan.erp.financereporting.support.DateRange;
import com.saravanan.erp.platform.idempotency.IdempotencyService;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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
@RequestMapping("/api/finance-reporting/v1")
public class PayablesController {

    private static final String VIEW = "hasAnyAuthority('" + FINANCE_VIEW + "', '" + FINANCE_PAYMENT_RECORD + "')";
    private static final String RECORD = "hasAuthority('" + FINANCE_PAYMENT_RECORD + "')";

    public record AllocationBody(@NotNull UUID invoiceId,
                                 @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 14, fraction = 2) BigDecimal amount) {
    }

    public record PaymentBody(@NotNull UUID vendorId, @NotNull UUID locationId, LocalDate paymentDate,
                              @NotNull @Pattern(regexp = "CASH|BANK_TRANSFER|CHEQUE|UPI") String methodCode, @Size(max = 60) String reference,
                              @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 14, fraction = 2) BigDecimal amount,
                              @Size(max = 500) String remarks, @Size(max = 100) List<@Valid @NotNull AllocationBody> allocations) {
    }

    public record CancelBody(@NotBlank @Size(max = 500) String reason) {
    }

    private final VendorPaymentService payments;
    private final PayablesQueries queries;
    private final Clock clock;

    public PayablesController(VendorPaymentService payments, PayablesQueries queries, Clock clock) {
        this.payments = payments;
        this.queries = queries;
        this.clock = clock;
    }

    @GetMapping("/vendor-balances")
    @PreAuthorize(VIEW)
    public PageResult<PayablesQueries.Balance> balances(@RequestParam(required = false) String q,
                                                        @RequestParam(defaultValue = "false") boolean outstandingOnly,
                                                        @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return queries.balances(q, outstandingOnly, today(), CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/vendors/{vendorId}/ledger")
    @PreAuthorize(VIEW)
    public PayablesQueries.Ledger ledger(@PathVariable UUID vendorId,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        DateRange range = DateRange.of(from, to, clock);
        return queries.ledger(vendorId, range.from(), range.to(), CurrentActor.locationScope());
    }

    @GetMapping("/vendors/{vendorId}/open-invoices")
    @PreAuthorize(VIEW)
    public List<PayablesQueries.OpenInvoice> openInvoices(@PathVariable UUID vendorId) {
        return queries.openInvoices(vendorId, today(), CurrentActor.locationScope());
    }

    @PostMapping("/vendors/{vendorId}:apply-credits")
    @PreAuthorize(RECORD)
    public Map<String, BigDecimal> applyCredits(@PathVariable UUID vendorId) {
        return Map.of("applied", payments.applyCredits(vendorId, CurrentActor.id()));
    }

    @GetMapping("/vendor-payments")
    @PreAuthorize(VIEW)
    public PageResult<Payment> list(@RequestParam(required = false) UUID vendorId,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return payments.list(vendorId, from, to, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/vendor-payments/{id}")
    @PreAuthorize(VIEW)
    public ResponseEntity<Payment> get(@PathVariable UUID id) {
        Payment payment = payments.get(id);
        CurrentActor.requireLocation(payment.locationId());
        return ok(payment);
    }

    @PostMapping("/vendor-payments")
    @PreAuthorize(RECORD)
    public ResponseEntity<Payment> record(@RequestHeader(name = IdempotencyService.HEADER, required = false) String key,
                                          @Valid @RequestBody PaymentBody body) {
        CurrentActor.requireLocation(body.locationId());
        Payment payment = payments.recordOnce(key, new VendorPaymentService.PaymentInput(body.vendorId(), body.locationId(), body.paymentDate(),
                body.methodCode(), body.reference(), body.amount(), body.remarks(), body.allocations() == null ? List.of()
                        : body.allocations().stream().map(a -> new VendorPaymentService.AllocationInput(a.invoiceId(), a.amount())).toList()),
                CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(payment.version())).body(payment);
    }

    @PostMapping("/vendor-payments/{id}:cancel")
    @PreAuthorize(RECORD)
    public ResponseEntity<Payment> cancel(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                          @Valid @RequestBody CancelBody body) {
        CurrentActor.requireLocation(payments.get(id).locationId());
        return ok(payments.cancel(id, ifMatch, body.reason(), CurrentActor.id()));
    }

    private LocalDate today() {
        return BusinessCalendar.businessDate(clock.instant());
    }

    private static ResponseEntity<Payment> ok(Payment payment) {
        return ResponseEntity.ok().eTag(EntityTags.of(payment.version())).body(payment);
    }
}
