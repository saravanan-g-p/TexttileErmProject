package com.saravanan.erp.inventorysales.pos;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Location;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Variant;
import com.saravanan.erp.inventorysales.stock.LedgerRow;
import com.saravanan.erp.inventorysales.stock.Movement;
import com.saravanan.erp.inventorysales.stock.MovementType;
import com.saravanan.erp.inventorysales.stock.Posting;
import com.saravanan.erp.inventorysales.stock.StockPosting;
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
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Walk-in bills (Phase 3, Section 7.1). A bill is final when it is saved: stock leaves the site, payments are
 * recorded and {@code sales.bill.finalized.v1} is published, all in one transaction. The Idempotency-Key the
 * till sends makes a retried request return the same bill instead of billing twice.
 *
 * <p>Rules: the price is the site's selling price for the day (a site price wins over the all-locations
 * price), never above MRP. A price change, or a discount above {@code erp.pos.max-discount-percent}, needs
 * {@code pos.bill.discount-override} and a reason. Payments must cover the total; only cash may exceed it, and
 * the excess is change. [PENDING-P2] Prices include tax; no tax is split out.
 */
@Service
public class BillService {

    public static final String NOT_FOUND = "BILL_NOT_FOUND";
    public static final String NOT_SALEABLE = "BILL_VARIANT_NOT_SALEABLE";
    public static final String PRICE_NOT_SET = "BILL_PRICE_NOT_SET";
    public static final String ABOVE_MRP = "BILL_PRICE_ABOVE_MRP";
    public static final String OVERRIDE_REQUIRED = "BILL_OVERRIDE_REQUIRED";
    public static final String BAD_DISCOUNT = "BILL_DISCOUNT_INVALID";
    public static final String PAYMENT_METHOD = "BILL_PAYMENT_METHOD_INVALID";
    public static final String REFERENCE_REQUIRED = "BILL_PAYMENT_REFERENCE_REQUIRED";
    public static final String PAYMENT_SHORT = "BILL_PAYMENT_SHORT";
    public static final String PAYMENT_EXCESS = "BILL_PAYMENT_EXCESS";
    public static final String CREDIT_NOTE_INVALID = "BILL_CREDIT_NOTE_INVALID";
    public static final String DAY_CLOSED = "POS_DAY_CLOSED";
    public static final String CANNOT_CANCEL = "BILL_CANNOT_CANCEL";
    public static final String NOT_A_SITE = "BILL_LOCATION_NOT_A_SITE";
    public static final String DOCUMENT_TYPE = "BILL";
    public static final String SOURCE_TYPE = "BILL";
    public static final String EVENT_FINALIZED = "sales.bill.finalized";
    public static final String EVENT_CANCELLED = "sales.bill.cancelled";

    public record LineInput(UUID variantId, UUID stockUnitId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountAmount,
                            BigDecimal discountPercent) {
    }

    public record PaymentInput(String methodCode, BigDecimal amount, String reference) {
    }

    public record BillInput(UUID locationId, UUID customerId, String overrideReason, List<LineInput> lines, List<PaymentInput> payments) {
    }

    public record Line(UUID id, int lineNo, UUID variantId, String sku, String description, String stockUom, UUID stockUnitId,
                       String label, BigDecimal quantity, BigDecimal mrp, BigDecimal listPrice, BigDecimal unitPrice,
                       BigDecimal discountAmount, BigDecimal netAmount, BigDecimal returnedQuantity) {
    }

    public record Payment(String methodCode, BigDecimal amount, String reference) {
    }

    public record Bill(UUID id, String number, UUID locationId, String locationCode, LocalDate businessDate, UUID customerId,
                       String customerName, String customerPhone, String status, BigDecimal grossAmount, BigDecimal discountAmount,
                       BigDecimal roundOff, BigDecimal total, BigDecimal changeGiven, String overrideReason, String cancelReason,
                       Instant createdAt, UUID createdBy, int version, List<Line> lines, List<Payment> payments) {
    }

    public record BillFinalized(UUID billId, String number, UUID locationId, LocalDate businessDate, UUID customerId, BigDecimal grossAmount,
                                BigDecimal discountAmount, BigDecimal roundOff, BigDecimal total, BigDecimal costValue,
                                List<Payment> payments) {
    }

    public record BillCancelled(UUID billId, String number, UUID locationId, LocalDate businessDate, BigDecimal total, List<Payment> payments) {
    }

    private record Priced(Variant variant, LineInput input, BigDecimal listPrice, BigDecimal price, BigDecimal discount, BigDecimal net) {
    }

    private final JdbcClient jdbc;
    private final ReadModels readModels;
    private final StockPosting posting;
    private final DocumentNumbers numbers;
    private final IdempotencyService idempotency;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final PosProperties properties;
    private final PosDays days;
    private final Clock clock;

    public BillService(DataSource dataSource, ReadModels readModels, StockPosting posting, DocumentNumbers numbers,
                       IdempotencyService idempotency, AuditWriter audit, OutboxWriter outbox, PosProperties properties, PosDays days,
                       Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.posting = posting;
        this.numbers = numbers;
        this.idempotency = idempotency;
        this.audit = audit;
        this.outbox = outbox;
        this.properties = properties;
        this.days = days;
        this.clock = clock;
    }

    @Transactional
    public Bill finalizeOnce(String idempotencyKey, BillInput input, boolean mayOverride, UUID actor) {
        return idempotency.execute("bill.finalize", idempotencyKey, input, Bill.class, () -> finalizeBill(input, mayOverride, actor));
    }

    private Bill finalizeBill(BillInput input, boolean mayOverride, UUID actor) {
        Location site = readModels.stockLocation(input.locationId());
        if (!site.isSite()) {
            throw ApiException.unprocessable(NOT_A_SITE, "Bill at a site, not at " + site.code());
        }
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        days.requireOpen(site.id(), today);
        if (input.customerId() != null && jdbc.sql("SELECT COUNT(*) FROM customer WHERE id = :id AND is_active").param("id", Sql.id(input.customerId()))
                .query(Long.class).single() == 0) {
            throw ApiException.unprocessable(CustomerService.NOT_FOUND, "No active customer " + input.customerId());
        }
        BigDecimal maxDiscount = properties.maxDiscountPercent();
        List<Priced> priced = new ArrayList<>();
        boolean override = false;
        int lineNo = 0;
        for (LineInput line : input.lines()) {
            lineNo++;
            Variant variant = readModels.activeVariant(line.variantId());
            if (!variant.saleable()) {
                throw ApiException.unprocessable(NOT_SALEABLE, variant.sku() + " is not for sale");
            }
            BigDecimal list = readModels.price(variant.id(), site.id(), today);
            BigDecimal price = line.unitPrice() != null ? line.unitPrice() : list;
            if (price == null) {
                throw ApiException.unprocessable(PRICE_NOT_SET, "No selling price for " + variant.sku() + " today");
            }
            price = price.setScale(2, RoundingMode.HALF_UP);
            if (variant.mrp() != null && price.compareTo(variant.mrp()) > 0) {
                throw ApiException.unprocessable(ABOVE_MRP, "Line " + lineNo + ": " + price + " is above the MRP " + variant.mrp());
            }
            if (list == null || price.compareTo(list) != 0) {
                override = true;
            }
            BigDecimal value = price.multiply(line.quantity()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal discount = BigDecimal.ZERO;
            if (line.discountAmount() != null) {
                discount = line.discountAmount().setScale(2, RoundingMode.HALF_UP);
            } else if (line.discountPercent() != null) {
                discount = value.multiply(line.discountPercent()).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
            }
            if (discount.signum() < 0 || discount.compareTo(value) > 0) {
                throw ApiException.unprocessable(BAD_DISCOUNT, "Line " + lineNo + ": the discount must be between 0 and " + value);
            }
            if (value.signum() > 0 && discount.movePointRight(2).compareTo(value.multiply(maxDiscount)) > 0) {
                override = true;
            }
            priced.add(new Priced(variant, line, list, price, discount, value.subtract(discount)));
        }
        String overrideReason = input.overrideReason() == null || input.overrideReason().isBlank() ? null : input.overrideReason().strip();
        if (override && (!mayOverride || overrideReason == null)) {
            throw ApiException.unprocessable(OVERRIDE_REQUIRED, "A changed price or a discount above " + maxDiscount.stripTrailingZeros().toPlainString()
                    + "% needs a supervisor and a reason");
        }
        BigDecimal gross = priced.stream().map(p -> p.price().multiply(p.input().quantity()).setScale(2, RoundingMode.HALF_UP))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal discount = priced.stream().map(Priced::discount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal subtotal = gross.subtract(discount);
        BigDecimal step = properties.roundTo();
        BigDecimal total = subtotal.divide(step, 0, RoundingMode.HALF_UP).multiply(step).setScale(2, RoundingMode.HALF_UP);
        BigDecimal roundOff = total.subtract(subtotal);

        UUID id = UuidV7.generate();
        List<Payment> payments = new ArrayList<>();
        List<Object[]> paymentRows = new ArrayList<>();
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal cash = BigDecimal.ZERO;
        List<Object[]> redemptions = new ArrayList<>();
        for (PaymentInput payment : input.payments()) {
            Object[] method = jdbc.sql("SELECT id, kind, requires_reference FROM rm_payment_method WHERE code = :code AND is_active")
                    .param("code", payment.methodCode())
                    .query((rs, n) -> new Object[] {Sql.uuid(rs, "id"), rs.getString("kind"), rs.getBoolean("requires_reference")}).optional()
                    .orElseThrow(() -> ApiException.unprocessable(PAYMENT_METHOD, "No active payment method " + payment.methodCode()));
            String reference = payment.reference() == null || payment.reference().isBlank() ? null : payment.reference().strip();
            if ((Boolean) method[2] && reference == null) {
                throw ApiException.unprocessable(REFERENCE_REQUIRED, payment.methodCode() + " needs a reference");
            }
            BigDecimal amount = payment.amount().setScale(2, RoundingMode.HALF_UP);
            if ("CREDIT_NOTE".equals(method[1])) {
                Object[] note = jdbc.sql("SELECT id, balance, status FROM credit_note WHERE number = :n FOR UPDATE").param("n", reference)
                        .query((rs, n) -> new Object[] {Sql.uuid(rs, "id"), rs.getBigDecimal("balance"), rs.getString("status")}).optional()
                        .orElseThrow(() -> ApiException.unprocessable(CREDIT_NOTE_INVALID, "No credit note " + reference));
                BigDecimal balance = (BigDecimal) note[1];
                if (!"OPEN".equals(note[2]) || balance.compareTo(amount) < 0) {
                    throw ApiException.unprocessable(CREDIT_NOTE_INVALID, "Credit note " + reference + " has " + balance + " left");
                }
                BigDecimal left = balance.subtract(amount);
                jdbc.sql("UPDATE credit_note SET balance = :b, status = :s, updated_at = :now WHERE id = :id").param("b", left)
                        .param("s", left.signum() == 0 ? "REDEEMED" : "OPEN").param("now", Sql.ts(now)).param("id", Sql.id((UUID) note[0])).update();
                redemptions.add(new Object[] {note[0], amount});
            }
            if ("CASH".equals(method[1])) {
                cash = cash.add(amount);
            }
            paid = paid.add(amount);
            payments.add(new Payment(payment.methodCode(), amount, reference));
            paymentRows.add(new Object[] {method[0], payment.methodCode(), amount, reference});
        }
        if (paid.compareTo(total) < 0) {
            throw ApiException.unprocessable(PAYMENT_SHORT, "Payments " + paid + " do not cover the total " + total);
        }
        BigDecimal change = paid.subtract(total);
        if (change.compareTo(cash) > 0) {
            throw ApiException.unprocessable(PAYMENT_EXCESS, "Only cash can be more than the total");
        }

        String number = numbers.next(DOCUMENT_TYPE, site.id(), site.code(), today);
        List<Movement> movements = priced.stream().map(p -> Movement.of(MovementType.SALE, site.id(), p.variant().id(),
                p.input().stockUnitId(), p.input().quantity())).toList();
        List<LedgerRow> rows = posting.post(new Posting(SOURCE_TYPE, id, number, today, null, actor, movements));
        Map<String, BigDecimal> costs = new HashMap<>();
        rows.forEach(r -> costs.put(r.variantId() + "/" + r.stockUnitId(), r.unitCost()));
        BigDecimal costValue = BigDecimal.ZERO;

        jdbc.sql("""
                INSERT INTO bill (id, number, location_id, business_date, customer_id, status, gross_amount, discount_amount, round_off, total,
                    cost_value, change_given, override_by, override_reason, created_at, created_by, version)
                VALUES (:id, :number, :location, :date, :customer, 'FINALIZED', :gross, :discount, :round, :total, 0, :change, :overrideBy,
                    :reason, :now, :actor, 0)
                """).param("id", Sql.id(id)).param("number", number).param("location", Sql.id(site.id())).param("date", Sql.date(today))
                .param("customer", Sql.id(input.customerId())).param("gross", gross).param("discount", discount).param("round", roundOff)
                .param("total", total).param("change", change).param("overrideBy", override ? Sql.id(actor) : null)
                .param("reason", override ? overrideReason : null).param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        lineNo = 0;
        for (Priced p : priced) {
            BigDecimal unitCost = costs.get(p.variant().id() + "/" + p.input().stockUnitId());
            costValue = costValue.add(unitCost.multiply(p.input().quantity()));
            jdbc.sql("""
                    INSERT INTO bill_line (id, bill_id, line_no, variant_id, stock_unit_id, quantity, mrp, list_price, unit_price, discount_amount,
                        net_amount, unit_cost, returned_quantity)
                    VALUES (:id, :bill, :no, :variant, :unit, :qty, :mrp, :list, :price, :discount, :net, :cost, 0)
                    """).param("id", Sql.id(UuidV7.generate())).param("bill", Sql.id(id)).param("no", ++lineNo)
                    .param("variant", Sql.id(p.variant().id())).param("unit", Sql.id(p.input().stockUnitId())).param("qty", p.input().quantity())
                    .param("mrp", p.variant().mrp()).param("list", p.listPrice()).param("price", p.price()).param("discount", p.discount())
                    .param("net", p.net()).param("cost", unitCost).update();
        }
        costValue = costValue.setScale(2, RoundingMode.HALF_UP);
        jdbc.sql("UPDATE bill SET cost_value = :cost WHERE id = :id").param("cost", costValue).param("id", Sql.id(id)).update();
        for (Object[] row : paymentRows) {
            jdbc.sql("""
                    INSERT INTO bill_payment (id, bill_id, payment_method_id, method_code, amount, reference)
                    VALUES (:id, :bill, :method, :code, :amount, :ref)
                    """).param("id", Sql.id(UuidV7.generate())).param("bill", Sql.id(id)).param("method", Sql.id((UUID) row[0]))
                    .param("code", row[1]).param("amount", row[2]).param("ref", row[3]).update();
        }
        for (Object[] r : redemptions) {
            jdbc.sql("INSERT INTO credit_note_redemption (id, credit_note_id, bill_id, amount, reversed, created_at) VALUES (:id, :note, :bill, :amount, FALSE, :now)")
                    .param("id", Sql.id(UuidV7.generate())).param("note", Sql.id((UUID) r[0])).param("bill", Sql.id(id)).param("amount", r[1])
                    .param("now", Sql.ts(now)).update();
        }
        String correlationId = CorrelationId.current();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("number", number);
        fields.put("total", total);
        audit.record(new AuditEntry("bill", id, "FINALIZE", override ? "PRICE_OVERRIDE" : null, override ? overrideReason : null, actor,
                site.id(), fields, correlationId));
        outbox.append(new OutboxEvent(EVENT_FINALIZED, 1, "bill", id, site.id().toString(), new BillFinalized(id, number, site.id(), today,
                input.customerId(), gross, discount, roundOff, total, costValue, payments)), correlationId);
        return get(id);
    }

    /** Cancels a bill on its own business day, before day close and before any return against it. */
    @Transactional
    public Bill cancel(UUID id, String ifMatch, String reason, UUID actor) {
        int version = jdbc.sql("SELECT version FROM bill WHERE id = :id FOR UPDATE").param("id", Sql.id(id)).query(Integer.class).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No bill " + id));
        EntityTags.check(ifMatch, version);
        Bill bill = get(id);
        Instant now = clock.instant();
        if (!"FINALIZED".equals(bill.status()) || !bill.businessDate().equals(BusinessCalendar.businessDate(now))) {
            throw ApiException.conflict(CANNOT_CANCEL, "Only a bill of today can be cancelled");
        }
        if (bill.lines().stream().anyMatch(l -> l.returnedQuantity().signum() > 0)) {
            throw ApiException.conflict(CANNOT_CANCEL, "Goods were returned against this bill");
        }
        days.requireOpen(bill.locationId(), bill.businessDate());
        List<Movement> back = new ArrayList<>();
        Map<UUID, BigDecimal> unitCosts = new HashMap<>();
        jdbc.sql("SELECT id, unit_cost FROM bill_line WHERE bill_id = :id").param("id", Sql.id(id))
                .query((rs, n) -> unitCosts.put(Sql.uuid(rs, "id"), rs.getBigDecimal("unit_cost"))).list();
        for (Line line : bill.lines()) {
            back.add(new Movement(MovementType.SALE_RETURN, bill.locationId(), line.variantId(), line.stockUnitId(), line.quantity(),
                    unitCosts.get(line.id())));
        }
        posting.post(new Posting(SOURCE_TYPE, id, bill.number(), bill.businessDate(), "BILL_CANCELLED", actor, back));
        jdbc.sql("""
                SELECT r.id, r.credit_note_id, r.amount FROM credit_note_redemption r WHERE r.bill_id = :id AND NOT r.reversed FOR UPDATE
                """).param("id", Sql.id(id)).query((rs, n) -> new Object[] {Sql.uuid(rs, "id"), Sql.uuid(rs, "credit_note_id"), rs.getBigDecimal("amount")})
                .list().forEach(r -> {
                    jdbc.sql("UPDATE credit_note SET balance = balance + :a, status = 'OPEN', updated_at = :now WHERE id = :id")
                            .param("a", r[2]).param("now", Sql.ts(now)).param("id", Sql.id((UUID) r[1])).update();
                    jdbc.sql("UPDATE credit_note_redemption SET reversed = TRUE WHERE id = :id").param("id", Sql.id((UUID) r[0])).update();
                });
        jdbc.sql("""
                UPDATE bill SET status = 'CANCELLED', cancelled_by = :actor, cancelled_at = :now, cancel_reason = :reason, version = version + 1
                WHERE id = :id
                """).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("reason", reason.strip()).param("id", Sql.id(id)).update();
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("bill", id, "CANCEL", "BILL_CANCELLED", reason.strip(), actor, bill.locationId(),
                Map.of("number", bill.number()), correlationId));
        outbox.append(new OutboxEvent(EVENT_CANCELLED, 1, "bill", id, bill.locationId().toString(), new BillCancelled(id, bill.number(),
                bill.locationId(), bill.businessDate(), bill.total(), bill.payments())), correlationId);
        return get(id);
    }

    private static final String SELECT = """
            SELECT b.*, l.code AS location_code, c.name AS customer_name, c.phone AS customer_phone FROM bill b
            JOIN rm_location l ON l.id = b.location_id LEFT JOIN customer c ON c.id = b.customer_id
            """;

    private static Bill header(ResultSet rs, int n) throws SQLException {
        return new Bill(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "location_id"), rs.getString("location_code"),
                Sql.date(rs, "business_date"), Sql.uuid(rs, "customer_id"), rs.getString("customer_name"), rs.getString("customer_phone"),
                rs.getString("status"), rs.getBigDecimal("gross_amount"), rs.getBigDecimal("discount_amount"), rs.getBigDecimal("round_off"),
                rs.getBigDecimal("total"), rs.getBigDecimal("change_given"), rs.getString("override_reason"), rs.getString("cancel_reason"),
                Sql.instant(rs, "created_at"), Sql.uuid(rs, "created_by"), rs.getInt("version"), List.of(), List.of());
    }

    @Transactional(readOnly = true)
    public Bill get(UUID id) {
        Bill h = jdbc.sql(SELECT + " WHERE b.id = :id").param("id", Sql.id(id)).query(BillService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No bill " + id));
        return withDetail(h);
    }

    @Transactional(readOnly = true)
    public Bill byNumber(String number) {
        Bill h = jdbc.sql(SELECT + " WHERE b.number = :n").param("n", number).query(BillService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No bill " + number));
        return withDetail(h);
    }

    private Bill withDetail(Bill h) {
        List<Line> lines = jdbc.sql("""
                SELECT l.*, v.sku, v.product_name, v.colour_code, v.size_code, v.stock_uom, u.label_code FROM bill_line l
                JOIN rm_variant v ON v.id = l.variant_id LEFT JOIN stock_unit u ON u.id = l.stock_unit_id WHERE l.bill_id = :id ORDER BY l.line_no
                """).param("id", Sql.id(h.id())).query((rs, n) -> {
                    String description = rs.getString("product_name") + (rs.getString("colour_code") == null ? "" : " " + rs.getString("colour_code"))
                            + (rs.getString("size_code") == null ? "" : " " + rs.getString("size_code"));
                    return new Line(Sql.uuid(rs, "id"), rs.getInt("line_no"), Sql.uuid(rs, "variant_id"), rs.getString("sku"), description,
                            rs.getString("stock_uom"), Sql.uuid(rs, "stock_unit_id"), rs.getString("label_code"), rs.getBigDecimal("quantity"),
                            rs.getBigDecimal("mrp"), rs.getBigDecimal("list_price"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("discount_amount"),
                            rs.getBigDecimal("net_amount"), rs.getBigDecimal("returned_quantity"));
                }).list();
        List<Payment> payments = jdbc.sql("SELECT method_code, amount, reference FROM bill_payment WHERE bill_id = :id ORDER BY method_code")
                .param("id", Sql.id(h.id())).query((rs, n) -> new Payment(rs.getString(1), rs.getBigDecimal(2), rs.getString(3))).list();
        return new Bill(h.id(), h.number(), h.locationId(), h.locationCode(), h.businessDate(), h.customerId(), h.customerName(),
                h.customerPhone(), h.status(), h.grossAmount(), h.discountAmount(), h.roundOff(), h.total(), h.changeGiven(), h.overrideReason(),
                h.cancelReason(), h.createdAt(), h.createdBy(), h.version(), lines, payments);
    }

    @Transactional(readOnly = true)
    public PageResult<Bill> list(UUID locationId, LocalDate from, LocalDate to, UUID customerId, String query, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            where.append(" AND b.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (from != null) {
            where.append(" AND b.business_date >= :from");
            params.put("from", Sql.date(from));
        }
        if (to != null) {
            where.append(" AND b.business_date <= :to");
            params.put("to", Sql.date(to));
        }
        if (customerId != null) {
            where.append(" AND b.customer_id = :customer");
            params.put("customer", Sql.id(customerId));
        }
        if (query != null && !query.isBlank()) {
            where.append(" AND (b.number LIKE :q OR c.phone LIKE :q)");
            params.put("q", Sql.contains(query));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND b.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM bill b LEFT JOIN customer c ON c.id = b.customer_id" + where).params(params)
                .query(Long.class).single();
        List<Bill> rows = jdbc.sql(SELECT + where + " ORDER BY b.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(BillService::header).list();
        return PageResult.of(rows, page, size, total);
    }
}
