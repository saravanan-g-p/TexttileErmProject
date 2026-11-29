package com.saravanan.erp.purchase.invoice;

import static com.saravanan.erp.purchase.support.Texts.blankToNull;
import static com.saravanan.erp.purchase.support.Texts.plain;

import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.numbering.DocumentNumbers;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels.Location;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels.Vendor;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vendor invoices with three-way match (Phase 3, Section 6.4): every line names the GRN line it bills, and is
 * checked against what was accepted (and not yet billed) and against the received and ordered price.
 * A quantity above what was received can never be posted. A price outside the tolerance can be posted only
 * by a user who may approve purchase orders, with a reason, and leaves a cost adjustment request (C2).
 *
 * <p>[PENDING-P2] The tax amount is typed from the vendor's invoice; nothing is calculated.
 */
@Service
public class InvoiceService {

    public static final String NOT_FOUND = "INVOICE_NOT_FOUND";
    public static final String WRONG_STATUS = "INVOICE_WRONG_STATUS";
    public static final String DUPLICATE = "INVOICE_ALREADY_ENTERED";
    public static final String GRN_LINE_INVALID = "INVOICE_GRN_LINE_INVALID";
    public static final String QUANTITY_EXCEEDS = "INVOICE_QUANTITY_EXCEEDS_RECEIVED";
    public static final String OVERRIDE_REQUIRED = "INVOICE_MISMATCH_OVERRIDE_REQUIRED";
    public static final String DOCUMENT_TYPE = "PINV";
    public static final String EVENT_TYPE = "purchase.invoice.posted";

    public static final String MATCHED = "MATCHED";
    public static final String QTY_EXCEEDS_RECEIVED = "QTY_EXCEEDS_RECEIVED";
    public static final String PRICE_DIFFERENCE = "PRICE_DIFFERENCE";

    public record LineInput(UUID grnLineId, BigDecimal quantity, BigDecimal unitPrice) {
    }

    public record InvoiceInput(UUID vendorId, UUID locationId, String vendorInvoiceNo, LocalDate invoiceDate, BigDecimal taxAmount,
                               BigDecimal otherCharges, List<LineInput> lines) {
    }

    public record Line(UUID id, int lineNo, UUID grnLineId, String grnNumber, UUID variantId, String sku, BigDecimal quantity,
                       BigDecimal unitPrice, BigDecimal amount, BigDecimal orderPrice, BigDecimal grnPrice, String matchResult) {
    }

    public record Invoice(UUID id, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId,
                          String vendorInvoiceNo, LocalDate invoiceDate, LocalDate dueDate, BigDecimal taxableAmount,
                          BigDecimal taxAmount, BigDecimal otherCharges, BigDecimal total, String status, String matchStatus,
                          String matchNotes, String overrideReason, Instant postedAt, int version, List<Line> lines) {
    }

    public record InvoicePosted(UUID invoiceId, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId,
                                String vendorInvoiceNo, LocalDate invoiceDate, LocalDate dueDate, BigDecimal taxableAmount,
                                BigDecimal taxAmount, BigDecimal otherCharges, BigDecimal total) {
    }

    private record Matched(LineInput input, UUID variantId, BigDecimal orderPrice, BigDecimal grnPrice, String result, String note) {
    }

    private final JdbcClient jdbc;
    private final PurchaseReadModels readModels;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final PurchaseProperties properties;
    private final Clock clock;

    public InvoiceService(DataSource dataSource, PurchaseReadModels readModels, DocumentNumbers numbers, AuditWriter audit,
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
    public Invoice create(InvoiceInput input, UUID actor) {
        UUID id = UuidV7.generate();
        Instant now = clock.instant();
        Vendor vendor = readModels.activeVendor(input.vendorId());
        Location site = readModels.site(input.locationId());
        try {
            jdbc.sql("""
                    INSERT INTO vendor_invoice (id, vendor_id, location_id, vendor_invoice_no, invoice_date, due_date, taxable_amount, tax_amount,
                        other_charges, total, status, match_status, created_at, created_by, updated_at, updated_by, version)
                    VALUES (:id, :vendor, :location, :no, :date, :due, 0, 0, 0, 0, 'DRAFT', 'MATCHED', :now, :actor, :now, :actor, 0)
                    """).param("id", Sql.id(id)).param("vendor", Sql.id(vendor.id())).param("location", Sql.id(site.id()))
                    .param("no", input.vendorInvoiceNo().strip()).param("date", Sql.date(input.invoiceDate()))
                    .param("due", Sql.date(input.invoiceDate().plusDays(vendor.paymentTermsDays())))
                    .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict(DUPLICATE, "Invoice " + input.vendorInvoiceNo() + " of this vendor is already entered");
        }
        writeLines(id, vendor, input);
        audit.record(AuditEntry.of("vendor_invoice", id, "CREATE", actor, Map.of("vendorInvoiceNo", input.vendorInvoiceNo()),
                CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Invoice update(UUID id, String ifMatch, InvoiceInput input, UUID actor) {
        lock(id, ifMatch);
        Vendor vendor = readModels.activeVendor(input.vendorId());
        Location site = readModels.site(input.locationId());
        try {
            jdbc.sql("""
                    UPDATE vendor_invoice SET vendor_id = :vendor, location_id = :location, vendor_invoice_no = :no, invoice_date = :date,
                        due_date = :due, updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id
                    """).param("vendor", Sql.id(vendor.id())).param("location", Sql.id(site.id())).param("no", input.vendorInvoiceNo().strip())
                    .param("date", Sql.date(input.invoiceDate())).param("due", Sql.date(input.invoiceDate().plusDays(vendor.paymentTermsDays())))
                    .param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict(DUPLICATE, "Invoice " + input.vendorInvoiceNo() + " of this vendor is already entered");
        }
        jdbc.sql("DELETE FROM vendor_invoice_line WHERE invoice_id = :id").param("id", Sql.id(id)).update();
        writeLines(id, vendor, input);
        audit.record(AuditEntry.of("vendor_invoice", id, "UPDATE", actor, Map.of("lines", input.lines().size()), CorrelationId.current()));
        return get(id);
    }

    private void writeLines(UUID invoiceId, Vendor vendor, InvoiceInput input) {
        List<Matched> matched = match(vendor.id(), input.lines(), false);
        BigDecimal taxable = BigDecimal.ZERO;
        int lineNo = 0;
        List<String> notes = new ArrayList<>();
        for (Matched m : matched) {
            BigDecimal amount = m.input().quantity().multiply(m.input().unitPrice()).setScale(2, RoundingMode.HALF_UP);
            taxable = taxable.add(amount);
            lineNo++;
            jdbc.sql("""
                    INSERT INTO vendor_invoice_line (id, invoice_id, line_no, grn_line_id, variant_id, quantity, unit_price, amount, order_price,
                        grn_price, match_result)
                    VALUES (:id, :inv, :no, :grnLine, :variant, :qty, :price, :amount, :orderPrice, :grnPrice, :result)
                    """).param("id", Sql.id(UuidV7.generate())).param("inv", Sql.id(invoiceId)).param("no", lineNo)
                    .param("grnLine", Sql.id(m.input().grnLineId())).param("variant", Sql.id(m.variantId()))
                    .param("qty", m.input().quantity()).param("price", m.input().unitPrice()).param("amount", amount)
                    .param("orderPrice", m.orderPrice()).param("grnPrice", m.grnPrice()).param("result", m.result()).update();
            if (m.note() != null) {
                notes.add("Line " + lineNo + ": " + m.note());
            }
        }
        BigDecimal tax = money(input.taxAmount());
        BigDecimal other = money(input.otherCharges());
        String notesText = notes.isEmpty() ? null : String.join("; ", notes);
        if (notesText != null && notesText.length() > 2000) {
            notesText = notesText.substring(0, 1997) + "...";
        }
        jdbc.sql("""
                UPDATE vendor_invoice SET taxable_amount = :taxable, tax_amount = :tax, other_charges = :other, total = :total,
                    match_status = :status, match_notes = :notes WHERE id = :id
                """).param("taxable", taxable).param("tax", tax).param("other", other).param("total", taxable.add(tax).add(other))
                .param("status", notes.isEmpty() ? MATCHED : "MISMATCH").param("notes", notesText).param("id", Sql.id(invoiceId)).update();
    }

    /** The match result of each line against the GRN and order. {@code lock} takes row locks for posting. */
    private List<Matched> match(UUID vendorId, List<LineInput> lines, boolean lock) {
        Map<UUID, BigDecimal> billedHere = new HashMap<>();
        List<Matched> result = new ArrayList<>();
        BigDecimal tolerance = properties.priceTolerancePercent().movePointLeft(2);
        for (LineInput line : lines) {
            Object[] grnLine = jdbc.sql("""
                    SELECT l.variant_id, l.accepted_quantity, l.invoiced_quantity, l.unit_price, g.vendor_id, g.status, g.number,
                        o.unit_price AS order_price
                    FROM grn_line l JOIN grn g ON g.id = l.grn_id LEFT JOIN purchase_order_line o ON o.id = l.order_line_id
                    WHERE l.id = :id""" + (lock ? " FOR UPDATE" : ""))
                    .param("id", Sql.id(line.grnLineId()))
                    .query((rs, n) -> new Object[] {Sql.uuid(rs, "variant_id"), rs.getBigDecimal("accepted_quantity"),
                            rs.getBigDecimal("invoiced_quantity"), rs.getBigDecimal("unit_price"), Sql.uuid(rs, "vendor_id"),
                            rs.getString("status"), rs.getString("number"), rs.getBigDecimal("order_price")})
                    .optional().orElseThrow(() -> ApiException.unprocessable(GRN_LINE_INVALID, "No GRN line " + line.grnLineId()));
            if (!"POSTED".equals(grnLine[5]) || !vendorId.equals(grnLine[4])) {
                throw ApiException.unprocessable(GRN_LINE_INVALID, "GRN line " + line.grnLineId() + " is not on a posted GRN of this vendor");
            }
            BigDecimal billed = ((BigDecimal) grnLine[2]).add(billedHere.getOrDefault(line.grnLineId(), BigDecimal.ZERO));
            BigDecimal available = ((BigDecimal) grnLine[1]).subtract(billed);
            billedHere.merge(line.grnLineId(), line.quantity(), BigDecimal::add);
            BigDecimal grnPrice = (BigDecimal) grnLine[3];
            BigDecimal orderPrice = (BigDecimal) grnLine[7];
            String outcome = MATCHED;
            String note = null;
            if (line.quantity().compareTo(available) > 0) {
                outcome = QTY_EXCEEDS_RECEIVED;
                note = "billed " + plain(line.quantity()) + " but only " + plain(available.max(BigDecimal.ZERO)) + " accepted and unbilled on "
                        + grnLine[6];
            } else if (outside(line.unitPrice(), grnPrice, tolerance) || (orderPrice != null && outside(line.unitPrice(), orderPrice, tolerance))) {
                outcome = PRICE_DIFFERENCE;
                note = "price " + plain(line.unitPrice()) + " against " + plain(grnPrice) + " received"
                        + (orderPrice != null ? " and " + plain(orderPrice) + " ordered" : "");
            }
            result.add(new Matched(line, (UUID) grnLine[0], orderPrice, grnPrice, outcome, note));
        }
        return result;
    }

    private static boolean outside(BigDecimal price, BigDecimal reference, BigDecimal tolerance) {
        return price.subtract(reference).abs().compareTo(reference.multiply(tolerance)) > 0;
    }

    @Transactional
    public Invoice post(UUID id, String ifMatch, boolean mayOverride, String overrideReason, UUID actor) {
        Invoice invoice = lock(id, ifMatch);
        List<LineInput> inputs = invoice.lines().stream().map(l -> new LineInput(l.grnLineId(), l.quantity(), l.unitPrice())).toList();
        List<Matched> matched = match(invoice.vendorId(), inputs, true);
        boolean priceMismatch = false;
        for (Matched m : matched) {
            if (QTY_EXCEEDS_RECEIVED.equals(m.result())) {
                throw ApiException.unprocessable(QUANTITY_EXCEEDS, "Cannot post: " + m.note());
            }
            priceMismatch |= PRICE_DIFFERENCE.equals(m.result());
        }
        if (priceMismatch && (!mayOverride || blankToNull(overrideReason) == null)) {
            throw ApiException.unprocessable(OVERRIDE_REQUIRED, "Prices do not match: a purchase approver must post it with a reason");
        }
        Instant now = clock.instant();
        for (Matched m : matched) {
            jdbc.sql("UPDATE grn_line SET invoiced_quantity = invoiced_quantity + :q WHERE id = :id").param("q", m.input().quantity())
                    .param("id", Sql.id(m.input().grnLineId())).update();
            if (m.input().unitPrice().compareTo(m.grnPrice()) != 0) {
                jdbc.sql("""
                        INSERT INTO cost_adjustment_request (id, invoice_id, grn_line_id, variant_id, quantity, received_price, invoiced_price,
                            difference, status, created_at, created_by)
                        VALUES (:id, :inv, :line, :variant, :qty, :received, :invoiced, :diff, 'OPEN', :now, :actor)
                        """).param("id", Sql.id(UuidV7.generate())).param("inv", Sql.id(id)).param("line", Sql.id(m.input().grnLineId()))
                        .param("variant", Sql.id(m.variantId())).param("qty", m.input().quantity()).param("received", m.grnPrice())
                        .param("invoiced", m.input().unitPrice())
                        .param("diff", m.input().unitPrice().subtract(m.grnPrice()).multiply(m.input().quantity()).setScale(2, RoundingMode.HALF_UP))
                        .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
            }
        }
        Location site = readModels.site(invoice.locationId());
        String number = numbers.next(DOCUMENT_TYPE, site.id(), site.code(), invoice.invoiceDate());
        jdbc.sql("""
                UPDATE vendor_invoice SET status = 'POSTED', number = :number, override_reason = :reason, posted_by = :actor, posted_at = :now,
                    updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("number", number).param("reason", priceMismatch ? blankToNull(overrideReason) : null).param("actor", Sql.id(actor))
                .param("now", Sql.ts(now)).param("id", Sql.id(id)).update();
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("vendor_invoice", id, "POST", priceMismatch ? "PRICE_OVERRIDE" : null,
                priceMismatch ? blankToNull(overrideReason) : null, actor, site.id(), Map.of("number", number, "total", invoice.total()),
                correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "vendor_invoice", id, invoice.vendorId().toString(), new InvoicePosted(id, number,
                invoice.vendorId(), invoice.vendorCode(), invoice.vendorName(), site.id(), invoice.vendorInvoiceNo(), invoice.invoiceDate(),
                invoice.dueDate(), invoice.taxableAmount(), invoice.taxAmount(), invoice.otherCharges(), invoice.total())), correlationId);
        return get(id);
    }

    @Transactional
    public Invoice cancel(UUID id, String ifMatch, UUID actor) {
        lock(id, ifMatch);
        // A cancelled draft frees its vendor invoice number for a corrected entry.
        jdbc.sql("""
                UPDATE vendor_invoice SET status = 'CANCELLED', vendor_invoice_no = CONCAT(LEFT(vendor_invoice_no, 30), '~', LEFT(HEX(id), 19)),
                    updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("vendor_invoice", id, "CANCEL", actor, Map.of("status", "CANCELLED"), CorrelationId.current()));
        return get(id);
    }

    private Invoice lock(UUID id, String ifMatch) {
        int version = jdbc.sql("SELECT version FROM vendor_invoice WHERE id = :id FOR UPDATE").param("id", Sql.id(id)).query(Integer.class)
                .optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No invoice " + id));
        EntityTags.check(ifMatch, version);
        Invoice invoice = get(id);
        if (!"DRAFT".equals(invoice.status())) {
            throw ApiException.conflict(WRONG_STATUS, "The invoice is " + invoice.status());
        }
        return invoice;
    }

    private static final String SELECT = """
            SELECT i.*, v.code AS vendor_code, v.name AS vendor_name FROM vendor_invoice i JOIN rm_vendor v ON v.id = i.vendor_id
            """;

    private static Invoice header(ResultSet rs, int n) throws SQLException {
        return new Invoice(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "vendor_id"), rs.getString("vendor_code"),
                rs.getString("vendor_name"), Sql.uuid(rs, "location_id"), rs.getString("vendor_invoice_no"), Sql.date(rs, "invoice_date"),
                Sql.date(rs, "due_date"), rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("tax_amount"), rs.getBigDecimal("other_charges"),
                rs.getBigDecimal("total"), rs.getString("status"), rs.getString("match_status"), rs.getString("match_notes"),
                rs.getString("override_reason"), Sql.instant(rs, "posted_at"), rs.getInt("version"), List.of());
    }

    @Transactional(readOnly = true)
    public Invoice get(UUID id) {
        Invoice h = jdbc.sql(SELECT + " WHERE i.id = :id").param("id", Sql.id(id)).query(InvoiceService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No invoice " + id));
        List<Line> lines = jdbc.sql("""
                SELECT l.*, v.sku, g.number AS grn_number FROM vendor_invoice_line l JOIN rm_variant v ON v.id = l.variant_id
                JOIN grn_line gl ON gl.id = l.grn_line_id JOIN grn g ON g.id = gl.grn_id WHERE l.invoice_id = :id ORDER BY l.line_no
                """).param("id", Sql.id(id)).query((rs, n) -> new Line(Sql.uuid(rs, "id"), rs.getInt("line_no"), Sql.uuid(rs, "grn_line_id"),
                rs.getString("grn_number"), Sql.uuid(rs, "variant_id"), rs.getString("sku"), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("unit_price"), rs.getBigDecimal("amount"), rs.getBigDecimal("order_price"), rs.getBigDecimal("grn_price"),
                rs.getString("match_result"))).list();
        return new Invoice(h.id(), h.number(), h.vendorId(), h.vendorCode(), h.vendorName(), h.locationId(), h.vendorInvoiceNo(),
                h.invoiceDate(), h.dueDate(), h.taxableAmount(), h.taxAmount(), h.otherCharges(), h.total(), h.status(), h.matchStatus(),
                h.matchNotes(), h.overrideReason(), h.postedAt(), h.version(), lines);
    }

    @Transactional(readOnly = true)
    public PageResult<Invoice> list(UUID vendorId, String status, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (vendorId != null) {
            where.append(" AND i.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND i.status IN (:status)");
            params.put("status", List.of(status.split(",")));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND i.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM vendor_invoice i" + where).params(params).query(Long.class).single();
        List<Invoice> rows = jdbc.sql(SELECT + where + " ORDER BY i.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(InvoiceService::header).list();
        return PageResult.of(rows, page, size, total);
    }

    /** GRN lines of a vendor with accepted quantity not yet billed, to pick from when entering an invoice. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> billable(UUID vendorId) {
        return jdbc.sql("""
                SELECT l.id, g.id AS grn_id, g.number, g.received_date, v.sku, v.product_name, l.accepted_quantity - l.invoiced_quantity AS open_quantity,
                    l.unit_price FROM grn_line l JOIN grn g ON g.id = l.grn_id JOIN rm_variant v ON v.id = l.variant_id
                WHERE g.vendor_id = :vendor AND g.status = 'POSTED' AND l.accepted_quantity > l.invoiced_quantity
                ORDER BY g.received_date, g.number, l.line_no
                """).param("vendor", Sql.id(vendorId)).query((rs, n) -> {
                    Map<String, Object> row = new java.util.LinkedHashMap<>();
                    row.put("grnLineId", Sql.uuid(rs, "id"));
                    row.put("grnId", Sql.uuid(rs, "grn_id"));
                    row.put("grnNumber", rs.getString("number"));
                    row.put("receivedDate", Sql.date(rs, "received_date"));
                    row.put("sku", rs.getString("sku"));
                    row.put("productName", rs.getString("product_name"));
                    row.put("openQuantity", rs.getBigDecimal("open_quantity"));
                    row.put("unitPrice", rs.getBigDecimal("unit_price"));
                    return row;
                }).list();
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(2) : value.setScale(2, RoundingMode.HALF_UP);
    }
}
