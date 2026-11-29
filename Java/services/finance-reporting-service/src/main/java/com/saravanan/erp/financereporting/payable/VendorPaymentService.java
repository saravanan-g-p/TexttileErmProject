package com.saravanan.erp.financereporting.payable;

import com.saravanan.erp.financereporting.readmodel.FinanceReadModels;
import com.saravanan.erp.financereporting.readmodel.FinanceReadModels.Location;
import com.saravanan.erp.financereporting.readmodel.FinanceReadModels.Vendor;
import com.saravanan.erp.financereporting.support.FinanceProperties;
import com.saravanan.erp.financereporting.voucher.Vouchers;
import com.saravanan.erp.financereporting.voucher.Vouchers.Line;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.idempotency.IdempotencyService;
import com.saravanan.erp.platform.numbering.DocumentNumbers;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vendor payments (Phase 3, Section 6.9). A payment is set against the invoices it names, or against the oldest
 * due invoices when it names none; what is left stays on account and is used by the next invoice. Cancelling a
 * payment releases its settlements and posts a reversal to the ledger and as a voucher.
 */
@Service
public class VendorPaymentService {

    public static final String NOT_FOUND = "VENDOR_PAYMENT_NOT_FOUND";
    public static final String INVALID_STATE = "VENDOR_PAYMENT_INVALID_STATE";
    public static final String FUTURE_DATE = "VENDOR_PAYMENT_FUTURE_DATE";
    public static final String ALLOCATION_INVALID = "VENDOR_PAYMENT_ALLOCATION_INVALID";
    public static final String EVENT_POSTED = "finance.vendor-payment.posted";
    public static final String EVENT_CANCELLED = "finance.vendor-payment.cancelled";

    public record AllocationInput(UUID invoiceId, BigDecimal amount) {
    }

    public record PaymentInput(UUID vendorId, UUID locationId, LocalDate paymentDate, String methodCode, String reference, BigDecimal amount,
                               String remarks, List<AllocationInput> allocations) {
    }

    public record Allocation(UUID invoiceId, String invoiceNumber, String vendorInvoiceNo, BigDecimal amount) {
    }

    public record Payment(UUID id, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId, String locationCode,
                          LocalDate paymentDate, String methodCode, String reference, BigDecimal amount, BigDecimal unallocatedAmount,
                          String status, String remarks, String cancelReason, Instant createdAt, int version, List<Allocation> allocations) {
    }

    public record PaymentEvent(UUID paymentId, String number, UUID vendorId, UUID locationId, LocalDate paymentDate, String methodCode,
                               BigDecimal amount) {
    }

    private final JdbcClient jdbc;
    private final FinanceReadModels readModels;
    private final Settlements settlements;
    private final Vouchers vouchers;
    private final FinanceProperties properties;
    private final DocumentNumbers numbers;
    private final IdempotencyService idempotency;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public VendorPaymentService(DataSource dataSource, FinanceReadModels readModels, Settlements settlements, Vouchers vouchers,
                                FinanceProperties properties, DocumentNumbers numbers, IdempotencyService idempotency, AuditWriter audit,
                                OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.settlements = settlements;
        this.vouchers = vouchers;
        this.properties = properties;
        this.numbers = numbers;
        this.idempotency = idempotency;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public Payment recordOnce(String idempotencyKey, PaymentInput input, UUID actor) {
        return idempotency.execute("vendor.payment", idempotencyKey, input, Payment.class, () -> record(input, actor));
    }

    private Payment record(PaymentInput input, UUID actor) {
        Vendor vendor = readModels.activeVendor(input.vendorId());
        Location location = readModels.location(input.locationId());
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        LocalDate date = input.paymentDate() != null ? input.paymentDate() : today;
        if (date.isAfter(today)) {
            throw ApiException.unprocessable(FUTURE_DATE, "A payment cannot be dated after today");
        }
        List<AllocationInput> allocations = input.allocations() == null ? List.of() : input.allocations();
        Set<UUID> seen = new HashSet<>();
        BigDecimal allocated = BigDecimal.ZERO;
        for (AllocationInput a : allocations) {
            if (!seen.add(a.invoiceId())) {
                throw ApiException.unprocessable(ALLOCATION_INVALID, "Invoice " + a.invoiceId() + " is listed twice");
            }
            allocated = allocated.add(a.amount());
        }
        if (allocated.compareTo(input.amount()) > 0) {
            throw ApiException.unprocessable(ALLOCATION_INVALID, "Allocations of " + allocated + " exceed the payment of " + input.amount());
        }
        settlements.lockVendor(vendor.id());
        UUID id = UuidV7.generate();
        String number = numbers.next("PAY", location.id(), location.code(), date);
        jdbc.sql("""
                INSERT INTO vendor_payment (id, number, vendor_id, location_id, payment_date, method_code, reference, amount, unallocated_amount,
                    status, remarks, created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :number, :vendor, :location, :date, :method, :reference, :amount, :amount, 'POSTED', :remarks, :now, :actor, :now,
                    :actor, 0)
                """).param("id", Sql.id(id)).param("number", number).param("vendor", Sql.id(vendor.id())).param("location", Sql.id(location.id()))
                .param("date", Sql.date(date)).param("method", input.methodCode()).param("reference", blankToNull(input.reference()))
                .param("amount", input.amount()).param("remarks", blankToNull(input.remarks())).param("now", Sql.ts(now))
                .param("actor", Sql.id(actor)).update();
        BigDecimal left = input.amount();
        if (allocations.isEmpty()) {
            left = settlements.settleOldest(vendor.id(), Settlements.PAYMENT, id, left);
        } else {
            for (AllocationInput a : allocations.stream().sorted(Comparator.comparing(AllocationInput::invoiceId)).toList()) {
                BigDecimal open = settlements.outstanding(vendor.id(), a.invoiceId());
                if (open == null) {
                    throw ApiException.unprocessable(ALLOCATION_INVALID, "Invoice " + a.invoiceId() + " is not an invoice of " + vendor.code());
                }
                if (a.amount().compareTo(open) > 0) {
                    throw ApiException.unprocessable(ALLOCATION_INVALID, "Only " + open + " is outstanding on invoice " + a.invoiceId());
                }
                left = left.subtract(settlements.settle(a.invoiceId(), Settlements.PAYMENT, id, a.amount()));
            }
        }
        jdbc.sql("UPDATE vendor_payment SET unallocated_amount = :left WHERE id = :id").param("left", left).param("id", Sql.id(id)).update();
        PayableHandlers.ledger(jdbc, clock, vendor.id(), location.id(), date, null, "PAYMENT", id, number, blankToNull(input.reference()),
                input.amount(), BigDecimal.ZERO);
        vouchers.write(Vouchers.Type.PAYMENT, date, location.id(), id, number, vendor.code(), "Payment to " + vendor.name() + " by "
                + input.methodCode(), List.of(
                        Line.debit(properties.ledger("creditors"), vendor.code(), input.amount()),
                        Line.credit(properties.methodLedger(input.methodCode()), null, input.amount())));
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("vendor_payment", id, "CREATE", null, blankToNull(input.remarks()), actor, location.id(),
                Map.of("number", number, "amount", input.amount(), "vendorId", vendor.id()), correlationId));
        outbox.append(new OutboxEvent(EVENT_POSTED, 1, "vendor_payment", id, vendor.id().toString(), new PaymentEvent(id, number, vendor.id(),
                location.id(), date, input.methodCode(), input.amount())), correlationId);
        return get(id);
    }

    @Transactional
    public Payment cancel(UUID id, String ifMatch, String reason, UUID actor) {
        Payment payment = get(id);
        settlements.lockVendor(payment.vendorId());
        int version = jdbc.sql("SELECT version FROM vendor_payment WHERE id = :id FOR UPDATE").param("id", Sql.id(id)).query(Integer.class).single();
        EntityTags.check(ifMatch, version);
        payment = get(id);
        if (!"POSTED".equals(payment.status())) {
            throw ApiException.conflict(INVALID_STATE, "Payment " + payment.number() + " is " + payment.status());
        }
        settlements.release(Settlements.PAYMENT, id);
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        jdbc.sql("""
                UPDATE vendor_payment SET status = 'CANCELLED', unallocated_amount = 0, cancel_reason = :reason, updated_at = :now,
                    updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("reason", reason.strip()).param("now", Sql.ts(now)).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        PayableHandlers.ledger(jdbc, clock, payment.vendorId(), payment.locationId(), today, null, "PAYMENT_REVERSAL", id, payment.number(),
                "Cancelled", BigDecimal.ZERO, payment.amount());
        vouchers.write(Vouchers.Type.PAYMENT_REVERSAL, today, payment.locationId(), id, payment.number(), payment.vendorCode(),
                "Cancelled payment " + payment.number() + ": " + reason.strip(), vouchers.reversalOf(Vouchers.Type.PAYMENT, id));
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("vendor_payment", id, "CANCEL", "PAYMENT_CANCELLED", reason.strip(), actor, payment.locationId(),
                Map.of("status", "CANCELLED"), correlationId));
        outbox.append(new OutboxEvent(EVENT_CANCELLED, 1, "vendor_payment", id, payment.vendorId().toString(), new PaymentEvent(id,
                payment.number(), payment.vendorId(), payment.locationId(), today, payment.methodCode(), payment.amount())), correlationId);
        settlements.applyCredits(payment.vendorId());
        return get(id);
    }

    /** Applies the vendor's on-account credits to open invoices. Returns the amount applied. */
    @Transactional
    public BigDecimal applyCredits(UUID vendorId, UUID actor) {
        readModels.vendor(vendorId);
        BigDecimal applied = settlements.applyCredits(vendorId);
        if (applied.signum() > 0) {
            audit.record(AuditEntry.of("vendor", vendorId, "APPLY_CREDITS", actor, Map.of("applied", applied), CorrelationId.current()));
        }
        return applied;
    }

    private static final String SELECT = """
            SELECT p.*, v.code AS vendor_code, v.name AS vendor_name, l.code AS location_code FROM vendor_payment p
            JOIN rm_vendor v ON v.id = p.vendor_id LEFT JOIN rm_location l ON l.id = p.location_id
            """;

    public Payment get(UUID id) {
        Payment header = jdbc.sql(SELECT + " WHERE p.id = :id").param("id", Sql.id(id)).query((rs, n) -> map(rs, List.of())).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No vendor payment " + id));
        List<Allocation> allocations = jdbc.sql("""
                SELECT s.invoice_id, i.number, i.vendor_invoice_no, s.amount FROM vendor_settlement s JOIN payable_invoice i ON i.id = s.invoice_id
                WHERE s.source_type = 'PAYMENT' AND s.source_id = :id ORDER BY i.due_date, i.number
                """).param("id", Sql.id(id))
                .query((rs, n) -> new Allocation(Sql.uuid(rs, "invoice_id"), rs.getString(2), rs.getString(3), rs.getBigDecimal(4))).list();
        return new Payment(header.id(), header.number(), header.vendorId(), header.vendorCode(), header.vendorName(), header.locationId(),
                header.locationCode(), header.paymentDate(), header.methodCode(), header.reference(), header.amount(), header.unallocatedAmount(),
                header.status(), header.remarks(), header.cancelReason(), header.createdAt(), header.version(), allocations);
    }

    public PageResult<Payment> list(UUID vendorId, LocalDate from, LocalDate to, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new java.util.HashMap<>();
        if (vendorId != null) {
            where.append(" AND p.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (from != null) {
            where.append(" AND p.payment_date >= :from");
            params.put("from", Sql.date(from));
        }
        if (to != null) {
            where.append(" AND p.payment_date <= :to");
            params.put("to", Sql.date(to));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND p.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM vendor_payment p" + where).params(params).query(Long.class).single();
        List<Payment> items = new ArrayList<>(jdbc.sql(SELECT + where + " ORDER BY p.payment_date DESC, p.id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long) page * size).query((rs, n) -> map(rs, List.of())).list());
        return PageResult.of(items, page, size, total);
    }

    private static Payment map(ResultSet rs, List<Allocation> allocations) throws SQLException {
        return new Payment(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "vendor_id"), rs.getString("vendor_code"),
                rs.getString("vendor_name"), Sql.uuid(rs, "location_id"), rs.getString("location_code"), Sql.date(rs, "payment_date"),
                rs.getString("method_code"), rs.getString("reference"), rs.getBigDecimal("amount"), rs.getBigDecimal("unallocated_amount"),
                rs.getString("status"), rs.getString("remarks"), rs.getString("cancel_reason"), Sql.instant(rs, "created_at"),
                rs.getInt("version"), allocations);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
