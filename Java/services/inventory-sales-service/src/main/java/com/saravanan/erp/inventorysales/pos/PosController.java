package com.saravanan.erp.inventorysales.pos;

import static com.saravanan.erp.platform.security.PermissionCatalog.CUSTOMER_MANAGE;
import static com.saravanan.erp.platform.security.PermissionCatalog.POS_BILL_CANCEL;
import static com.saravanan.erp.platform.security.PermissionCatalog.POS_BILL_CREATE;
import static com.saravanan.erp.platform.security.PermissionCatalog.POS_DAY_CLOSE;
import static com.saravanan.erp.platform.security.PermissionCatalog.POS_DISCOUNT_OVERRIDE;
import static com.saravanan.erp.platform.security.PermissionCatalog.POS_RETURN_CREATE;
import static com.saravanan.erp.platform.security.PermissionCatalog.REPORT_VIEW;

import com.saravanan.erp.inventorysales.pos.BillService.Bill;
import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.stock.StockPosting;
import com.saravanan.erp.inventorysales.stock.StockQueries;
import com.saravanan.erp.platform.idempotency.IdempotencyService;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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

/** The point-of-sale API: item lookup, customers, bills, returns, credit notes and day close. */
@RestController
@RequestMapping("/api/inventory-sales/v1")
public class PosController {

    private static final String CASHIER = "hasAnyAuthority('" + POS_BILL_CREATE + "', '" + POS_RETURN_CREATE + "', '" + POS_DAY_CLOSE
            + "', '" + REPORT_VIEW + "')";

    public record CustomerBody(@NotNull @Pattern(regexp = "[0-9]{10,15}") String phone, @NotBlank @Size(max = 120) String name,
                               @Email @Size(max = 254) String email, @Size(max = 80) String city, @Size(max = 500) String notes, Boolean active) {

        CustomerService.CustomerInput input() {
            return new CustomerService.CustomerInput(phone, name, email, city, notes, active);
        }
    }

    public record BillLineBody(@NotNull UUID variantId, UUID stockUnitId,
                               @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity,
                               @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal unitPrice,
                               @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal discountAmount,
                               @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal discountPercent) {
    }

    public record PaymentBody(@NotBlank @Size(max = 20) String methodCode,
                              @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 14, fraction = 2) BigDecimal amount,
                              @Size(max = 60) String reference) {
    }

    public record BillBody(@NotNull UUID locationId, UUID customerId, @Size(max = 200) String overrideReason,
                           @NotEmpty @Size(max = 200) List<@Valid @NotNull BillLineBody> lines,
                           @NotEmpty @Size(max = 10) List<@Valid @NotNull PaymentBody> payments) {
    }

    public record CancelBody(@NotBlank @Size(max = 200) String reason) {
    }

    public record ReturnLineBody(@NotNull UUID billLineId,
                                 @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    public record ReturnBody(@NotNull UUID billId, @NotNull UUID locationId, @NotBlank @Size(max = 200) String reason,
                             @NotNull @Pattern(regexp = "CASH|CREDIT_NOTE") String refundMode,
                             @NotEmpty @Size(max = 200) List<@Valid @NotNull ReturnLineBody> lines) {
    }

    public record PosItem(ReadModels.Variant variant, BigDecimal price, BigDecimal onHand, StockQueries.UnitView unit) {
    }

    private final CustomerService customers;
    private final BillService bills;
    private final SalesReturnService returns;
    private final PosDays days;
    private final ReadModels readModels;
    private final StockQueries stock;
    private final StockPosting posting;
    private final Clock clock;

    public PosController(CustomerService customers, BillService bills, SalesReturnService returns, PosDays days, ReadModels readModels,
                         StockQueries stock, StockPosting posting, Clock clock) {
        this.customers = customers;
        this.bills = bills;
        this.returns = returns;
        this.days = days;
        this.readModels = readModels;
        this.stock = stock;
        this.posting = posting;
        this.clock = clock;
    }

    /** Scan at the till: a roll or piece label, a variant barcode or a SKU, with today's price and stock at the site. */
    @GetMapping("/pos/items/{code}")
    @PreAuthorize("hasAuthority('" + POS_BILL_CREATE + "')")
    public PosItem item(@PathVariable String code, @RequestParam UUID locationId) {
        CurrentActor.requireLocation(locationId);
        var unit = stock.unit(code);
        ReadModels.Variant variant = unit.map(u -> readModels.variant(u.unit().variantId()))
                .or(() -> readModels.variantByBarcode(code))
                .orElseThrow(() -> ApiException.notFound("CODE_NOT_FOUND", "Nothing has the code " + code));
        BigDecimal price = readModels.price(variant.id(), locationId, BusinessCalendar.businessDate(clock.instant()));
        BigDecimal onHand = posting.balance(locationId, variant.id(), unit.map(u -> u.unit().id()).orElse(null));
        return new PosItem(variant, price, onHand, unit.orElse(null));
    }

    @GetMapping("/customers")
    @PreAuthorize("hasAnyAuthority('" + POS_BILL_CREATE + "', '" + CUSTOMER_MANAGE + "', '" + POS_RETURN_CREATE + "')")
    public PageResult<CustomerService.Customer> customers(@RequestParam(required = false) String q, @RequestParam(required = false) Integer page,
                                                          @RequestParam(required = false) Integer size) {
        return customers.search(q, PageResult.page(page), PageResult.size(size, 20));
    }

    @GetMapping("/customers/{id}")
    @PreAuthorize("hasAnyAuthority('" + POS_BILL_CREATE + "', '" + CUSTOMER_MANAGE + "', '" + POS_RETURN_CREATE + "')")
    public ResponseEntity<CustomerService.Customer> customer(@PathVariable UUID id) {
        var customer = customers.get(id);
        return ResponseEntity.ok().eTag(EntityTags.of(customer.version())).body(customer);
    }

    @PostMapping("/customers")
    @PreAuthorize("hasAnyAuthority('" + POS_BILL_CREATE + "', '" + CUSTOMER_MANAGE + "')")
    public ResponseEntity<CustomerService.Customer> createCustomer(@Valid @RequestBody CustomerBody body) {
        var customer = customers.create(body.input(), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(customer.version())).body(customer);
    }

    @PutMapping("/customers/{id}")
    @PreAuthorize("hasAuthority('" + CUSTOMER_MANAGE + "')")
    public ResponseEntity<CustomerService.Customer> updateCustomer(@PathVariable UUID id,
                                                                   @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                                   @Valid @RequestBody CustomerBody body) {
        var customer = customers.update(id, ifMatch, body.input(), CurrentActor.id());
        return ResponseEntity.ok().eTag(EntityTags.of(customer.version())).body(customer);
    }

    @PostMapping("/bills")
    @PreAuthorize("hasAuthority('" + POS_BILL_CREATE + "')")
    public ResponseEntity<Bill> finalizeBill(@RequestHeader(name = IdempotencyService.HEADER, required = false) String key,
                                             @Valid @RequestBody BillBody body) {
        CurrentActor.requireLocation(body.locationId());
        Bill bill = bills.finalizeOnce(key, new BillService.BillInput(body.locationId(), body.customerId(), body.overrideReason(),
                body.lines().stream().map(l -> new BillService.LineInput(l.variantId(), l.stockUnitId(), l.quantity(), l.unitPrice(),
                        l.discountAmount(), l.discountPercent())).toList(),
                body.payments().stream().map(p -> new BillService.PaymentInput(p.methodCode(), p.amount(), p.reference())).toList()),
                CurrentActor.has(POS_DISCOUNT_OVERRIDE), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(bill.version())).body(bill);
    }

    @GetMapping("/bills")
    @PreAuthorize(CASHIER)
    public PageResult<Bill> bills(@RequestParam(required = false) UUID locationId,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                  @RequestParam(required = false) UUID customerId, @RequestParam(required = false) String q,
                                  @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return bills.list(locationId, from, to, customerId, q, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/bills/{id}")
    @PreAuthorize(CASHIER)
    public ResponseEntity<Bill> bill(@PathVariable UUID id) {
        Bill bill = bills.get(id);
        return ResponseEntity.ok().eTag(EntityTags.of(bill.version())).body(bill);
    }

    /** Finds a bill by its printed number, for returns at any site. */
    @GetMapping("/bills/by-number")
    @PreAuthorize(CASHIER)
    public ResponseEntity<Bill> billByNumber(@RequestParam String number) {
        Bill bill = bills.byNumber(number);
        return ResponseEntity.ok().eTag(EntityTags.of(bill.version())).body(bill);
    }

    @PostMapping("/bills/{id}:cancel")
    @PreAuthorize("hasAuthority('" + POS_BILL_CANCEL + "')")
    public ResponseEntity<Bill> cancel(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                       @Valid @RequestBody CancelBody body) {
        CurrentActor.requireLocation(bills.get(id).locationId());
        Bill bill = bills.cancel(id, ifMatch, body.reason(), CurrentActor.id());
        return ResponseEntity.ok().eTag(EntityTags.of(bill.version())).body(bill);
    }

    @PostMapping("/sales-returns")
    @PreAuthorize("hasAuthority('" + POS_RETURN_CREATE + "')")
    public ResponseEntity<SalesReturnService.SalesReturn> createReturn(@RequestHeader(name = IdempotencyService.HEADER, required = false) String key,
                                                                       @Valid @RequestBody ReturnBody body) {
        CurrentActor.requireLocation(body.locationId());
        var created = returns.createOnce(key, new SalesReturnService.ReturnInput(body.billId(), body.locationId(), body.reason(), body.refundMode(),
                body.lines().stream().map(l -> new SalesReturnService.LineInput(l.billLineId(), l.quantity())).toList()), CurrentActor.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/sales-returns")
    @PreAuthorize(CASHIER)
    public PageResult<SalesReturnService.SalesReturn> salesReturns(@RequestParam(required = false) UUID locationId,
                                                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                                   @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return returns.list(locationId, from, to, CurrentActor.locationScope(), PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/sales-returns/{id}")
    @PreAuthorize(CASHIER)
    public SalesReturnService.SalesReturn salesReturn(@PathVariable UUID id) {
        return returns.get(id);
    }

    @GetMapping("/credit-notes/by-number")
    @PreAuthorize(CASHIER)
    public SalesReturnService.CreditNote creditNote(@RequestParam String number) {
        return returns.creditNote(number);
    }

    @GetMapping("/pos-days/{locationId}/{date}")
    @PreAuthorize(CASHIER)
    public PosDays.DaySummary day(@PathVariable UUID locationId, @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        CurrentActor.requireLocation(locationId);
        return days.summary(locationId, date);
    }

    @PostMapping("/pos-days/{locationId}/{date}:close")
    @PreAuthorize("hasAuthority('" + POS_DAY_CLOSE + "')")
    public PosDays.DaySummary closeDay(@PathVariable UUID locationId, @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        CurrentActor.requireLocation(locationId);
        return days.close(locationId, date, CurrentActor.id());
    }
}
