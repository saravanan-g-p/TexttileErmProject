package com.saravanan.erp.purchase.order;

import static com.saravanan.erp.purchase.support.Texts.blankToNull;

import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.numbering.DocumentNumbers;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels.Location;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels.Vendor;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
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
 * Purchase orders (Phase 3, Section 6.1): DRAFT, then SUBMITTED with its number, then APPROVED by a user with
 * {@code purchase.order.approve}. Goods receipts move it to PARTIALLY_RECEIVED and RECEIVED. An order with
 * nothing received can be cancelled; a partly received one can be closed for the rest.
 */
@Service
public class PurchaseOrderService {

    public static final String NOT_FOUND = "PURCHASE_ORDER_NOT_FOUND";
    public static final String WRONG_STATUS = "PURCHASE_ORDER_WRONG_STATUS";
    public static final String DUPLICATE_VARIANT = "PURCHASE_ORDER_DUPLICATE_VARIANT";
    public static final String DOCUMENT_TYPE = "PO";

    public record LineInput(UUID variantId, BigDecimal quantity, BigDecimal unitPrice) {
    }

    public record OrderInput(UUID vendorId, UUID locationId, LocalDate orderDate, LocalDate expectedDate, String remarks,
                             List<LineInput> lines) {
    }

    public record Line(UUID id, int lineNo, UUID variantId, String sku, String productName, String stockUom, BigDecimal quantity,
                       BigDecimal unitPrice, BigDecimal amount, BigDecimal receivedQuantity, BigDecimal pendingQuantity) {
    }

    public record Order(UUID id, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId,
                        String locationCode, LocalDate orderDate, LocalDate expectedDate, String status, String remarks,
                        BigDecimal totalValue, UUID approvedBy, Instant approvedAt, String closedReason, Instant createdAt,
                        int version, List<Line> lines) {
    }

    private final JdbcClient jdbc;
    private final PurchaseReadModels readModels;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final Clock clock;

    public PurchaseOrderService(DataSource dataSource, PurchaseReadModels readModels, DocumentNumbers numbers, AuditWriter audit,
                                Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Order create(OrderInput input, UUID actor) {
        Vendor vendor = readModels.activeVendor(input.vendorId());
        Location site = readModels.site(input.locationId());
        UUID id = UuidV7.generate();
        Instant now = clock.instant();
        LocalDate orderDate = input.orderDate() != null ? input.orderDate() : BusinessCalendar.businessDate(now);
        jdbc.sql("""
                INSERT INTO purchase_order (id, vendor_id, location_id, order_date, expected_date, status, remarks, total_value,
                    created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :vendor, :location, :date, :expected, 'DRAFT', :remarks, 0, :now, :actor, :now, :actor, 0)
                """).param("id", Sql.id(id)).param("vendor", Sql.id(vendor.id())).param("location", Sql.id(site.id()))
                .param("date", Sql.date(orderDate)).param("expected", Sql.date(input.expectedDate()))
                .param("remarks", blankToNull(input.remarks())).param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        writeLines(id, input.lines());
        audit.record(AuditEntry.of("purchase_order", id, "CREATE", actor, Map.of("vendor", vendor.code(), "location", site.code()),
                CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Order update(UUID id, String ifMatch, OrderInput input, UUID actor) {
        Order order = lock(id, ifMatch, Set.of("DRAFT"));
        Vendor vendor = readModels.activeVendor(input.vendorId());
        Location site = readModels.site(input.locationId());
        jdbc.sql("""
                UPDATE purchase_order SET vendor_id = :vendor, location_id = :location, order_date = :date, expected_date = :expected,
                    remarks = :remarks, updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("vendor", Sql.id(vendor.id())).param("location", Sql.id(site.id()))
                .param("date", Sql.date(input.orderDate() != null ? input.orderDate() : order.orderDate()))
                .param("expected", Sql.date(input.expectedDate())).param("remarks", blankToNull(input.remarks()))
                .param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        jdbc.sql("DELETE FROM purchase_order_line WHERE order_id = :id").param("id", Sql.id(id)).update();
        writeLines(id, input.lines());
        audit.record(AuditEntry.of("purchase_order", id, "UPDATE", actor, Map.of("lines", input.lines().size()), CorrelationId.current()));
        return get(id);
    }

    private void writeLines(UUID orderId, List<LineInput> lines) {
        Set<UUID> seen = new HashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        int lineNo = 0;
        for (LineInput line : lines) {
            readModels.purchasableVariant(line.variantId());
            if (!seen.add(line.variantId())) {
                throw ApiException.unprocessable(DUPLICATE_VARIANT, "Each variant may appear on one line only");
            }
            lineNo++;
            jdbc.sql("""
                    INSERT INTO purchase_order_line (id, order_id, line_no, variant_id, quantity, unit_price, received_quantity)
                    VALUES (:id, :order, :no, :variant, :qty, :price, 0)
                    """).param("id", Sql.id(UuidV7.generate())).param("order", Sql.id(orderId)).param("no", lineNo)
                    .param("variant", Sql.id(line.variantId())).param("qty", line.quantity()).param("price", line.unitPrice()).update();
            total = total.add(line.quantity().multiply(line.unitPrice()));
        }
        jdbc.sql("UPDATE purchase_order SET total_value = :total WHERE id = :id")
                .param("total", total.setScale(2, RoundingMode.HALF_UP)).param("id", Sql.id(orderId)).update();
    }

    @Transactional
    public Order submit(UUID id, String ifMatch, UUID actor) {
        Order order = lock(id, ifMatch, Set.of("DRAFT"));
        Location site = readModels.site(order.locationId());
        String number = numbers.next(DOCUMENT_TYPE, site.id(), site.code(), order.orderDate());
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE purchase_order SET status = 'SUBMITTED', number = :number, submitted_by = :actor, submitted_at = :now,
                    updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("number", number).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("purchase_order", id, "SUBMIT", actor, Map.of("number", number), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Order approve(UUID id, String ifMatch, UUID actor) {
        lock(id, ifMatch, Set.of("SUBMITTED"));
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE purchase_order SET status = 'APPROVED', approved_by = :actor, approved_at = :now, updated_at = :now,
                    updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("purchase_order", id, "APPROVE", actor, Map.of("status", "APPROVED"), CorrelationId.current()));
        return get(id);
    }

    /** Back to DRAFT for changes, before approval. */
    @Transactional
    public Order reopen(UUID id, String ifMatch, UUID actor) {
        lock(id, ifMatch, Set.of("SUBMITTED"));
        jdbc.sql("UPDATE purchase_order SET status = 'DRAFT', updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id")
                .param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("purchase_order", id, "REOPEN", actor, Map.of("status", "DRAFT"), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Order cancel(UUID id, String ifMatch, String reason, UUID actor) {
        Order order = lock(id, ifMatch, Set.of("DRAFT", "SUBMITTED", "APPROVED"));
        boolean received = order.lines().stream().anyMatch(l -> l.receivedQuantity().signum() > 0);
        if (received) {
            throw ApiException.conflict(WRONG_STATUS, "Goods were received against this order: close it instead");
        }
        return finish(order, "CANCELLED", reason, actor);
    }

    @Transactional
    public Order close(UUID id, String ifMatch, String reason, UUID actor) {
        Order order = lock(id, ifMatch, Set.of("PARTIALLY_RECEIVED", "APPROVED"));
        return finish(order, "CLOSED", reason, actor);
    }

    private Order finish(Order order, String status, String reason, UUID actor) {
        jdbc.sql("""
                UPDATE purchase_order SET status = :status, closed_reason = :reason, updated_at = :now, updated_by = :actor,
                    version = version + 1 WHERE id = :id
                """).param("status", status).param("reason", blankToNull(reason)).param("now", Sql.ts(clock.instant()))
                .param("actor", Sql.id(actor)).param("id", Sql.id(order.id())).update();
        audit.record(new AuditEntry("purchase_order", order.id(), status.equals("CLOSED") ? "CLOSE" : "CANCEL", null,
                blankToNull(reason), actor, order.locationId(), Map.of("status", status), CorrelationId.current()));
        return get(order.id());
    }

    private Order lock(UUID id, String ifMatch, Set<String> allowed) {
        int version = jdbc.sql("SELECT version FROM purchase_order WHERE id = :id FOR UPDATE").param("id", Sql.id(id))
                .query(Integer.class).optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No purchase order " + id));
        EntityTags.check(ifMatch, version);
        Order order = get(id);
        if (!allowed.contains(order.status())) {
            throw ApiException.conflict(WRONG_STATUS, "The purchase order is " + order.status());
        }
        return order;
    }

    private static final String SELECT = """
            SELECT o.*, v.code AS vendor_code, v.name AS vendor_name, l.code AS location_code FROM purchase_order o
            JOIN rm_vendor v ON v.id = o.vendor_id JOIN rm_location l ON l.id = o.location_id
            """;

    private static Order header(ResultSet rs, int n) throws SQLException {
        return new Order(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "vendor_id"), rs.getString("vendor_code"),
                rs.getString("vendor_name"), Sql.uuid(rs, "location_id"), rs.getString("location_code"), Sql.date(rs, "order_date"),
                Sql.date(rs, "expected_date"), rs.getString("status"), rs.getString("remarks"), rs.getBigDecimal("total_value"),
                Sql.uuid(rs, "approved_by"), Sql.instant(rs, "approved_at"), rs.getString("closed_reason"), Sql.instant(rs, "created_at"),
                rs.getInt("version"), List.of());
    }

    @Transactional(readOnly = true)
    public Order get(UUID id) {
        Order h = jdbc.sql(SELECT + " WHERE o.id = :id").param("id", Sql.id(id)).query(PurchaseOrderService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No purchase order " + id));
        List<Line> lines = jdbc.sql("""
                SELECT l.*, v.sku, v.product_name, v.stock_uom FROM purchase_order_line l JOIN rm_variant v ON v.id = l.variant_id
                WHERE l.order_id = :id ORDER BY l.line_no
                """).param("id", Sql.id(id)).query((rs, n) -> {
                    BigDecimal qty = rs.getBigDecimal("quantity");
                    BigDecimal received = rs.getBigDecimal("received_quantity");
                    BigDecimal price = rs.getBigDecimal("unit_price");
                    return new Line(Sql.uuid(rs, "id"), rs.getInt("line_no"), Sql.uuid(rs, "variant_id"), rs.getString("sku"),
                            rs.getString("product_name"), rs.getString("stock_uom"), qty, price,
                            qty.multiply(price).setScale(2, RoundingMode.HALF_UP), received, qty.subtract(received).max(BigDecimal.ZERO));
                }).list();
        return new Order(h.id(), h.number(), h.vendorId(), h.vendorCode(), h.vendorName(), h.locationId(), h.locationCode(),
                h.orderDate(), h.expectedDate(), h.status(), h.remarks(), h.totalValue(), h.approvedBy(), h.approvedAt(),
                h.closedReason(), h.createdAt(), h.version(), lines);
    }

    @Transactional(readOnly = true)
    public PageResult<Order> list(UUID vendorId, UUID locationId, String status, String query, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (vendorId != null) {
            where.append(" AND o.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (locationId != null) {
            where.append(" AND o.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND o.status IN (:status)");
            params.put("status", List.of(status.split(",")));
        }
        if (query != null && !query.isBlank()) {
            where.append(" AND (o.number LIKE :q OR v.name LIKE :name)");
            params.put("q", Sql.contains(query));
            params.put("name", Sql.contains(query));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND o.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM purchase_order o JOIN rm_vendor v ON v.id = o.vendor_id" + where)
                .params(params).query(Long.class).single();
        List<Order> rows = jdbc.sql(SELECT + where + " ORDER BY o.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(PurchaseOrderService::header).list();
        return PageResult.of(rows, page, size, total);
    }
}
