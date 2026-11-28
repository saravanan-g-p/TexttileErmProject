package com.saravanan.erp.purchase.grn;

import static com.saravanan.erp.purchase.support.Texts.blankToNull;
import static com.saravanan.erp.purchase.support.Texts.plain;

import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.numbering.DocumentNumbers;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels.Location;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels.Variant;
import com.saravanan.erp.purchase.support.PurchaseProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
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
 * Goods receipts with QC and landed cost (Phase 3, Section 6.2). A GRN is created as a draft, QC records
 * the accepted and rejected quantity of each line (or each roll and piece), and posting it:
 * <ul>
 *   <li>spreads freight and other charges over the accepted value ([PROVISIONAL] allocation by value);</li>
 *   <li>adds the accepted quantity to the purchase order lines, within the over-receipt tolerance;</li>
 *   <li>publishes {@code purchase.grn.posted.v1}, on which inventory receives accepted goods into the site and
 *       rejected goods into its QUARANTINE location (H8) and labels every roll, piece and lot.</li>
 * </ul>
 */
@Service
public class GrnService {

    public static final String NOT_FOUND = "GRN_NOT_FOUND";
    public static final String WRONG_STATUS = "GRN_WRONG_STATUS";
    public static final String QC_PENDING = "GRN_QC_PENDING";
    public static final String ORDER_NOT_OPEN = "GRN_ORDER_NOT_OPEN";
    public static final String ORDER_MISMATCH = "GRN_ORDER_MISMATCH";
    public static final String OVER_RECEIPT = "GRN_OVER_RECEIPT";
    public static final String UNITS_REQUIRED = "GRN_UNITS_REQUIRED";
    public static final String UNITS_NOT_ALLOWED = "GRN_UNITS_NOT_ALLOWED";
    public static final String PRICE_REQUIRED = "GRN_PRICE_REQUIRED";
    public static final String BAD_QC = "GRN_QC_INVALID";
    public static final String CHARGES_WITHOUT_ACCEPTED = "GRN_CHARGES_WITHOUT_ACCEPTED_GOODS";
    public static final String DOCUMENT_TYPE = "GRN";
    public static final String EVENT_TYPE = "purchase.grn.posted";

    public record UnitInput(BigDecimal quantity, String lotNumber) {
    }

    public record LineInput(UUID orderLineId, UUID variantId, BigDecimal quantity, BigDecimal unitPrice, List<UnitInput> units) {
    }

    public record GrnInput(UUID orderId, UUID vendorId, UUID locationId, String vendorDocumentNo, LocalDate vendorDocumentDate,
                           LocalDate receivedDate, BigDecimal freight, BigDecimal otherCharges, String remarks, List<LineInput> lines) {
    }

    public record QcLine(UUID lineId, BigDecimal rejectedQuantity, String rejectionReason, List<UUID> rejectedUnitIds) {
    }

    public record Unit(UUID id, int seq, BigDecimal quantity, String lotNumber, boolean accepted, boolean returned) {
    }

    public record Line(UUID id, int lineNo, UUID orderLineId, UUID variantId, String sku, String productName, String stockUom,
                       String trackingMode, BigDecimal receivedQuantity, BigDecimal acceptedQuantity, BigDecimal rejectedQuantity,
                       String rejectionReason, BigDecimal unitPrice, BigDecimal landedUnitCost, BigDecimal returnedQuantity,
                       BigDecimal invoicedQuantity, List<Unit> units) {
    }

    public record Grn(UUID id, String number, UUID orderId, String orderNumber, UUID vendorId, String vendorCode, String vendorName,
                      UUID locationId, String locationCode, String vendorDocumentNo, LocalDate vendorDocumentDate,
                      LocalDate receivedDate, BigDecimal freight, BigDecimal otherCharges, String status, String qcStatus,
                      String remarks, Instant postedAt, int version, List<Line> lines) {
    }

    public record UnitPosted(UUID unitRef, BigDecimal quantity, String lotNumber, boolean accepted) {
    }

    public record LinePosted(UUID grnLineId, UUID variantId, BigDecimal acceptedQuantity, BigDecimal rejectedQuantity,
                             BigDecimal unitPrice, BigDecimal landedUnitCost, List<UnitPosted> units) {
    }

    public record GrnPosted(UUID grnId, String number, UUID vendorId, UUID siteId, LocalDate businessDate, BigDecimal acceptedValue,
                            BigDecimal charges, UUID postedBy, List<LinePosted> lines) {
    }

    private final JdbcClient jdbc;
    private final PurchaseReadModels readModels;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final PurchaseProperties properties;
    private final Clock clock;

    public GrnService(DataSource dataSource, PurchaseReadModels readModels, DocumentNumbers numbers, AuditWriter audit,
                      OutboxWriter outbox, PurchaseProperties properties, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.numbers = numbers;
        this.audit = audit;
        this.outbox = outbox;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public Grn create(GrnInput input, UUID actor) {
        UUID id = UuidV7.generate();
        Instant now = clock.instant();
        Header header = header(input);
        jdbc.sql("""
                INSERT INTO grn (id, order_id, vendor_id, location_id, vendor_document_no, vendor_document_date, received_date, freight,
                    other_charges, status, qc_status, remarks, created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :order, :vendor, :location, :docno, :docdate, :received, :freight, :other, 'DRAFT', 'PENDING', :remarks,
                    :now, :actor, :now, :actor, 0)
                """).param("id", Sql.id(id)).param("order", Sql.id(input.orderId())).param("vendor", Sql.id(header.vendorId))
                .param("location", Sql.id(header.site.id())).param("docno", blankToNull(input.vendorDocumentNo()))
                .param("docdate", Sql.date(input.vendorDocumentDate())).param("received", Sql.date(header.receivedDate))
                .param("freight", money(input.freight())).param("other", money(input.otherCharges()))
                .param("remarks", blankToNull(input.remarks())).param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        writeLines(id, input.orderId(), input.lines());
        audit.record(AuditEntry.of("grn", id, "CREATE", actor, Map.of("lines", input.lines().size()), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Grn update(UUID id, String ifMatch, GrnInput input, UUID actor) {
        lock(id, ifMatch);
        Header header = header(input);
        jdbc.sql("""
                UPDATE grn SET order_id = :order, vendor_id = :vendor, location_id = :location, vendor_document_no = :docno,
                    vendor_document_date = :docdate, received_date = :received, freight = :freight, other_charges = :other,
                    remarks = :remarks, qc_status = 'PENDING', qc_by = NULL, qc_at = NULL, updated_at = :now, updated_by = :actor,
                    version = version + 1 WHERE id = :id
                """).param("order", Sql.id(input.orderId())).param("vendor", Sql.id(header.vendorId))
                .param("location", Sql.id(header.site.id())).param("docno", blankToNull(input.vendorDocumentNo()))
                .param("docdate", Sql.date(input.vendorDocumentDate())).param("received", Sql.date(header.receivedDate))
                .param("freight", money(input.freight())).param("other", money(input.otherCharges()))
                .param("remarks", blankToNull(input.remarks())).param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor))
                .param("id", Sql.id(id)).update();
        jdbc.sql("DELETE FROM grn_line WHERE grn_id = :id").param("id", Sql.id(id)).update();
        writeLines(id, input.orderId(), input.lines());
        audit.record(AuditEntry.of("grn", id, "UPDATE", actor, Map.of("lines", input.lines().size()), CorrelationId.current()));
        return get(id);
    }

    private record Header(UUID vendorId, Location site, LocalDate receivedDate) {
    }

    private Header header(GrnInput input) {
        Location site = readModels.site(input.locationId());
        UUID vendorId = input.vendorId();
        if (input.orderId() != null) {
            Map<String, Object> order = jdbc.sql("SELECT vendor_id, location_id, status FROM purchase_order WHERE id = :id")
                    .param("id", Sql.id(input.orderId()))
                    .query((rs, n) -> Map.<String, Object>of("vendor", Sql.uuid(rs, "vendor_id"), "location", Sql.uuid(rs, "location_id"),
                            "status", rs.getString("status")))
                    .optional().orElseThrow(() -> ApiException.unprocessable(ORDER_NOT_OPEN, "No purchase order " + input.orderId()));
            if (!Set.of("APPROVED", "PARTIALLY_RECEIVED").contains((String) order.get("status"))) {
                throw ApiException.unprocessable(ORDER_NOT_OPEN, "The purchase order is " + order.get("status"));
            }
            if (vendorId != null && !vendorId.equals(order.get("vendor"))) {
                throw ApiException.unprocessable(ORDER_MISMATCH, "The purchase order is for another vendor");
            }
            if (!site.id().equals(order.get("location"))) {
                throw ApiException.unprocessable(ORDER_MISMATCH, "The purchase order is for another location");
            }
            vendorId = (UUID) order.get("vendor");
        }
        if (vendorId == null) {
            throw ApiException.unprocessable(PurchaseReadModels.VENDOR_NOT_FOUND, "Name the vendor or the purchase order");
        }
        readModels.activeVendor(vendorId);
        LocalDate received = input.receivedDate() != null ? input.receivedDate() : BusinessCalendar.businessDate(clock.instant());
        return new Header(vendorId, site, received);
    }

    private void writeLines(UUID grnId, UUID orderId, List<LineInput> lines) {
        int lineNo = 0;
        Set<UUID> orderLines = new HashSet<>();
        for (LineInput line : lines) {
            lineNo++;
            Variant variant = readModels.purchasableVariant(line.variantId());
            BigDecimal price = line.unitPrice();
            if (orderId != null) {
                if (line.orderLineId() == null || !orderLines.add(line.orderLineId())) {
                    throw ApiException.unprocessable(ORDER_MISMATCH, "Line " + lineNo + ": name a different purchase order line");
                }
                Object[] orderLine = jdbc.sql("SELECT variant_id, unit_price FROM purchase_order_line WHERE id = :id AND order_id = :order")
                        .param("id", Sql.id(line.orderLineId())).param("order", Sql.id(orderId))
                        .query((rs, n) -> new Object[] {Sql.uuid(rs, "variant_id"), rs.getBigDecimal("unit_price")}).optional()
                        .orElseThrow(() -> ApiException.unprocessable(ORDER_MISMATCH, "Line is not on the purchase order"));
                if (!variant.id().equals(orderLine[0])) {
                    throw ApiException.unprocessable(ORDER_MISMATCH, "Line " + lineNo + " is not the ordered variant");
                }
                if (price == null) {
                    price = (BigDecimal) orderLine[1];
                }
            } else if (line.orderLineId() != null) {
                throw ApiException.unprocessable(ORDER_MISMATCH, "Line " + lineNo + " names an order line but the GRN has no order");
            }
            if (price == null) {
                throw ApiException.unprocessable(PRICE_REQUIRED, "Line " + lineNo + ": enter the unit price");
            }
            List<UnitInput> units = line.units() == null ? List.of() : line.units();
            BigDecimal quantity;
            if (variant.tracked()) {
                if (units.isEmpty()) {
                    throw ApiException.unprocessable(UNITS_REQUIRED, "Line " + lineNo + ": enter each " + variant.trackingMode().toLowerCase()
                            + " of " + variant.sku() + " with its quantity");
                }
                quantity = units.stream().map(UnitInput::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            } else {
                if (!units.isEmpty()) {
                    throw ApiException.unprocessable(UNITS_NOT_ALLOWED, "Line " + lineNo + ": " + variant.sku() + " is not tracked by unit");
                }
                if (line.quantity() == null || line.quantity().signum() <= 0) {
                    throw ApiException.unprocessable(BAD_QC, "Line " + lineNo + ": enter the received quantity");
                }
                quantity = line.quantity();
            }
            UUID lineId = UuidV7.generate();
            jdbc.sql("""
                    INSERT INTO grn_line (id, grn_id, line_no, order_line_id, variant_id, received_quantity, accepted_quantity,
                        rejected_quantity, unit_price, returned_quantity, invoiced_quantity)
                    VALUES (:id, :grn, :no, :orderLine, :variant, :qty, :qty, 0, :price, 0, 0)
                    """).param("id", Sql.id(lineId)).param("grn", Sql.id(grnId)).param("no", lineNo)
                    .param("orderLine", Sql.id(line.orderLineId())).param("variant", Sql.id(variant.id())).param("qty", quantity)
                    .param("price", price).update();
            int seq = 0;
            for (UnitInput unit : units) {
                if (unit.quantity() == null || unit.quantity().signum() <= 0) {
                    throw ApiException.unprocessable(UNITS_REQUIRED, "Line " + lineNo + ": every unit needs a quantity");
                }
                jdbc.sql("""
                        INSERT INTO grn_line_unit (id, grn_line_id, seq, quantity, lot_number, accepted, returned)
                        VALUES (:id, :line, :seq, :qty, :lot, TRUE, FALSE)
                        """).param("id", Sql.id(UuidV7.generate())).param("line", Sql.id(lineId)).param("seq", ++seq)
                        .param("qty", unit.quantity()).param("lot", blankToNull(unit.lotNumber())).update();
            }
        }
    }

    /** Records QC. Lines not named are fully accepted. Rolls and pieces are rejected whole. */
    @Transactional
    public Grn recordQc(UUID id, String ifMatch, List<QcLine> qc, UUID actor) {
        Grn grn = lock(id, ifMatch);
        Map<UUID, Line> lines = new HashMap<>();
        grn.lines().forEach(l -> lines.put(l.id(), l));
        for (Line line : grn.lines()) {
            jdbc.sql("UPDATE grn_line SET accepted_quantity = received_quantity, rejected_quantity = 0, rejection_reason = NULL WHERE id = :id")
                    .param("id", Sql.id(line.id())).update();
            jdbc.sql("UPDATE grn_line_unit SET accepted = TRUE WHERE grn_line_id = :id").param("id", Sql.id(line.id())).update();
        }
        for (QcLine entry : qc) {
            Line line = lines.get(entry.lineId());
            if (line == null) {
                throw ApiException.unprocessable(BAD_QC, "Line " + entry.lineId() + " is not on this GRN");
            }
            BigDecimal rejected;
            if (!line.units().isEmpty()) {
                Set<UUID> rejectedUnits = new HashSet<>(entry.rejectedUnitIds() == null ? List.of() : entry.rejectedUnitIds());
                rejected = BigDecimal.ZERO;
                for (Unit unit : line.units()) {
                    if (rejectedUnits.remove(unit.id())) {
                        rejected = rejected.add(unit.quantity());
                        jdbc.sql("UPDATE grn_line_unit SET accepted = FALSE WHERE id = :id").param("id", Sql.id(unit.id())).update();
                    }
                }
                if (!rejectedUnits.isEmpty()) {
                    throw ApiException.unprocessable(BAD_QC, "Line " + line.lineNo() + ": rejected units are not on the line");
                }
            } else {
                rejected = entry.rejectedQuantity() == null ? BigDecimal.ZERO : entry.rejectedQuantity();
                if (rejected.signum() < 0 || rejected.compareTo(line.receivedQuantity()) > 0) {
                    throw ApiException.unprocessable(BAD_QC, "Line " + line.lineNo() + ": rejected quantity must be between 0 and "
                            + plain(line.receivedQuantity()));
                }
            }
            jdbc.sql("""
                    UPDATE grn_line SET rejected_quantity = :rejected, accepted_quantity = received_quantity - :rejected,
                        rejection_reason = :reason WHERE id = :id
                    """).param("rejected", rejected).param("reason", rejected.signum() > 0 ? blankToNull(entry.rejectionReason()) : null)
                    .param("id", Sql.id(line.id())).update();
        }
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE grn SET qc_status = 'RECORDED', qc_by = :actor, qc_at = :now, updated_at = :now, updated_by = :actor,
                    version = version + 1 WHERE id = :id
                """).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("grn", id, "QC", actor, Map.of("rejectedLines", qc.size()), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Grn post(UUID id, String ifMatch, UUID actor) {
        Grn grn = lock(id, ifMatch);
        if (!"RECORDED".equals(grn.qcStatus())) {
            throw ApiException.conflict(QC_PENDING, "Record QC before posting the GRN");
        }
        if (grn.orderId() != null) {
            receiveAgainstOrder(grn);
        }
        BigDecimal charges = grn.freight().add(grn.otherCharges());
        BigDecimal acceptedValue = grn.lines().stream().map(l -> l.acceptedQuantity().multiply(l.unitPrice()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (charges.signum() > 0 && acceptedValue.signum() == 0) {
            throw ApiException.unprocessable(CHARGES_WITHOUT_ACCEPTED, "Freight and charges need accepted goods to be spread over");
        }
        List<LinePosted> posted = new ArrayList<>();
        for (Line line : grn.lines()) {
            BigDecimal landed = line.unitPrice();
            if (charges.signum() > 0) {
                // Each accepted rupee carries the same share of the charges.
                landed = line.unitPrice().add(line.unitPrice().multiply(charges).divide(acceptedValue, 10, RoundingMode.HALF_UP));
            }
            landed = landed.setScale(4, RoundingMode.HALF_UP);
            jdbc.sql("UPDATE grn_line SET landed_unit_cost = :cost WHERE id = :id").param("cost", landed).param("id", Sql.id(line.id())).update();
            List<UnitPosted> units = line.units().stream().map(u -> new UnitPosted(u.id(), u.quantity(), u.lotNumber(), u.accepted())).toList();
            posted.add(new LinePosted(line.id(), line.variantId(), line.acceptedQuantity(), line.rejectedQuantity(), line.unitPrice(),
                    landed, units));
        }
        Location site = readModels.site(grn.locationId());
        String number = numbers.next(DOCUMENT_TYPE, site.id(), site.code(), grn.receivedDate());
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE grn SET status = 'POSTED', number = :number, posted_by = :actor, posted_at = :now, updated_at = :now,
                    updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("number", number).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("id", Sql.id(id)).update();
        String correlationId = CorrelationId.current();
        audit.record(AuditEntry.of("grn", id, "POST", actor, Map.of("number", number, "acceptedValue", acceptedValue), correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "grn", id, site.id().toString(), new GrnPosted(id, number, grn.vendorId(), site.id(),
                grn.receivedDate(), acceptedValue.setScale(2, RoundingMode.HALF_UP), charges, actor, posted)), correlationId);
        return get(id);
    }

    private void receiveAgainstOrder(Grn grn) {
        String status = jdbc.sql("SELECT status FROM purchase_order WHERE id = :id FOR UPDATE").param("id", Sql.id(grn.orderId()))
                .query(String.class).single();
        if (!Set.of("APPROVED", "PARTIALLY_RECEIVED").contains(status)) {
            throw ApiException.conflict(ORDER_NOT_OPEN, "The purchase order is " + status);
        }
        BigDecimal allowance = BigDecimal.ONE.add(properties.overReceiptPercent().movePointLeft(2));
        for (Line line : grn.lines()) {
            BigDecimal[] orderLine = jdbc.sql("SELECT quantity, received_quantity FROM purchase_order_line WHERE id = :id")
                    .param("id", Sql.id(line.orderLineId()))
                    .query((rs, n) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2)}).single();
            BigDecimal after = orderLine[1].add(line.acceptedQuantity());
            BigDecimal limit = orderLine[0].multiply(allowance);
            if (after.compareTo(limit) > 0) {
                throw ApiException.unprocessable(OVER_RECEIPT, "Line " + line.lineNo() + " (" + line.sku() + "): " + plain(after)
                        + " received against " + plain(orderLine[0]) + " ordered, more than the " + plain(properties.overReceiptPercent())
                        + "% allowed");
            }
            jdbc.sql("UPDATE purchase_order_line SET received_quantity = :after WHERE id = :id").param("after", after)
                    .param("id", Sql.id(line.orderLineId())).update();
        }
        long open = jdbc.sql("SELECT COUNT(*) FROM purchase_order_line WHERE order_id = :id AND received_quantity < quantity")
                .param("id", Sql.id(grn.orderId())).query(Long.class).single();
        jdbc.sql("UPDATE purchase_order SET status = :status, version = version + 1, updated_at = :now WHERE id = :id")
                .param("status", open == 0 ? "RECEIVED" : "PARTIALLY_RECEIVED").param("now", Sql.ts(clock.instant()))
                .param("id", Sql.id(grn.orderId())).update();
    }

    @Transactional
    public Grn cancel(UUID id, String ifMatch, UUID actor) {
        lock(id, ifMatch);
        jdbc.sql("UPDATE grn SET status = 'CANCELLED', updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id")
                .param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("grn", id, "CANCEL", actor, Map.of("status", "CANCELLED"), CorrelationId.current()));
        return get(id);
    }

    private Grn lock(UUID id, String ifMatch) {
        int version = jdbc.sql("SELECT version FROM grn WHERE id = :id FOR UPDATE").param("id", Sql.id(id)).query(Integer.class)
                .optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No GRN " + id));
        EntityTags.check(ifMatch, version);
        Grn grn = get(id);
        if (!"DRAFT".equals(grn.status())) {
            throw ApiException.conflict(WRONG_STATUS, "The GRN is " + grn.status());
        }
        return grn;
    }

    private static final String SELECT = """
            SELECT g.*, o.number AS order_number, v.code AS vendor_code, v.name AS vendor_name, l.code AS location_code FROM grn g
            JOIN rm_vendor v ON v.id = g.vendor_id JOIN rm_location l ON l.id = g.location_id
            LEFT JOIN purchase_order o ON o.id = g.order_id
            """;

    private static Grn header(ResultSet rs, int n) throws SQLException {
        return new Grn(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "order_id"), rs.getString("order_number"),
                Sql.uuid(rs, "vendor_id"), rs.getString("vendor_code"), rs.getString("vendor_name"), Sql.uuid(rs, "location_id"),
                rs.getString("location_code"), rs.getString("vendor_document_no"), Sql.date(rs, "vendor_document_date"),
                Sql.date(rs, "received_date"), rs.getBigDecimal("freight"), rs.getBigDecimal("other_charges"), rs.getString("status"),
                rs.getString("qc_status"), rs.getString("remarks"), Sql.instant(rs, "posted_at"), rs.getInt("version"), List.of());
    }

    @Transactional(readOnly = true)
    public Grn get(UUID id) {
        Grn h = jdbc.sql(SELECT + " WHERE g.id = :id").param("id", Sql.id(id)).query(GrnService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No GRN " + id));
        Map<UUID, List<Unit>> units = new HashMap<>();
        jdbc.sql("""
                SELECT u.* FROM grn_line_unit u JOIN grn_line l ON l.id = u.grn_line_id WHERE l.grn_id = :id ORDER BY u.seq
                """).param("id", Sql.id(id)).query((rs, n) -> {
                    units.computeIfAbsent(Sql.uuid(rs, "grn_line_id"), k -> new ArrayList<>()).add(new Unit(Sql.uuid(rs, "id"),
                            rs.getInt("seq"), rs.getBigDecimal("quantity"), rs.getString("lot_number"), rs.getBoolean("accepted"),
                            rs.getBoolean("returned")));
                    return 0;
                }).list();
        List<Line> lines = jdbc.sql("""
                SELECT l.*, v.sku, v.product_name, v.stock_uom, v.tracking_mode FROM grn_line l JOIN rm_variant v ON v.id = l.variant_id
                WHERE l.grn_id = :id ORDER BY l.line_no
                """).param("id", Sql.id(id)).query((rs, n) -> {
                    UUID lineId = Sql.uuid(rs, "id");
                    return new Line(lineId, rs.getInt("line_no"), Sql.uuid(rs, "order_line_id"), Sql.uuid(rs, "variant_id"),
                            rs.getString("sku"), rs.getString("product_name"), rs.getString("stock_uom"), rs.getString("tracking_mode"),
                            rs.getBigDecimal("received_quantity"), rs.getBigDecimal("accepted_quantity"), rs.getBigDecimal("rejected_quantity"),
                            rs.getString("rejection_reason"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("landed_unit_cost"),
                            rs.getBigDecimal("returned_quantity"), rs.getBigDecimal("invoiced_quantity"), units.getOrDefault(lineId, List.of()));
                }).list();
        return new Grn(h.id(), h.number(), h.orderId(), h.orderNumber(), h.vendorId(), h.vendorCode(), h.vendorName(), h.locationId(),
                h.locationCode(), h.vendorDocumentNo(), h.vendorDocumentDate(), h.receivedDate(), h.freight(), h.otherCharges(),
                h.status(), h.qcStatus(), h.remarks(), h.postedAt(), h.version(), lines);
    }

    @Transactional(readOnly = true)
    public PageResult<Grn> list(UUID vendorId, UUID locationId, String status, String query, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (vendorId != null) {
            where.append(" AND g.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (locationId != null) {
            where.append(" AND g.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND g.status IN (:status)");
            params.put("status", List.of(status.split(",")));
        }
        if (query != null && !query.isBlank()) {
            where.append(" AND (g.number LIKE :q OR g.vendor_document_no LIKE :q OR v.name LIKE :q)");
            params.put("q", Sql.contains(query));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND g.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM grn g JOIN rm_vendor v ON v.id = g.vendor_id" + where).params(params)
                .query(Long.class).single();
        List<Grn> rows = jdbc.sql(SELECT + where + " ORDER BY g.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(GrnService::header).list();
        return PageResult.of(rows, page, size, total);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }
}
