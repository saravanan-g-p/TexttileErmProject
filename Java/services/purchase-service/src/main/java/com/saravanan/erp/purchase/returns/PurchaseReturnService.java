package com.saravanan.erp.purchase.returns;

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
import com.saravanan.erp.platform.web.PageResult;
import com.saravanan.erp.purchase.grn.GrnService;
import com.saravanan.erp.purchase.grn.GrnService.Grn;
import com.saravanan.erp.purchase.grn.GrnService.Line;
import com.saravanan.erp.purchase.grn.GrnService.Unit;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels;
import com.saravanan.erp.purchase.readmodel.PurchaseReadModels.Location;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purchase returns of QC-rejected goods (H8): stock leaves the site's QUARANTINE location when inventory
 * applies {@code purchase.return.posted.v1}, and a debit note for the returned value is written at once.
 * Rejected goods are returned at the price they were received at (no landed cost).
 */
@Service
public class PurchaseReturnService {

    public static final String NOT_FOUND = "PURCHASE_RETURN_NOT_FOUND";
    public static final String GRN_NOT_POSTED = "PURCHASE_RETURN_GRN_NOT_POSTED";
    public static final String EXCEEDS_REJECTED = "PURCHASE_RETURN_EXCEEDS_REJECTED";
    public static final String UNIT_INVALID = "PURCHASE_RETURN_UNIT_INVALID";
    public static final String DOCUMENT_TYPE = "PRN";
    public static final String EVENT_TYPE = "purchase.return.posted";

    public record LineInput(UUID grnLineId, BigDecimal quantity, UUID grnUnitId) {
    }

    public record ReturnInput(UUID grnId, String reason, BigDecimal taxAmount, List<LineInput> lines) {
    }

    public record ReturnLine(UUID id, int lineNo, UUID grnLineId, UUID grnUnitId, UUID variantId, String sku, BigDecimal quantity,
                             BigDecimal unitPrice, BigDecimal amount) {
    }

    public record PurchaseReturn(UUID id, String number, UUID grnId, String grnNumber, UUID vendorId, String vendorName, UUID locationId,
                                 LocalDate returnDate, String reason, BigDecimal totalValue, UUID debitNoteId, String debitNoteNumber,
                                 Instant createdAt, List<ReturnLine> lines) {
    }

    public record LinePosted(UUID variantId, UUID grnUnitRef, BigDecimal quantity, BigDecimal unitPrice) {
    }

    public record ReturnPosted(UUID returnId, String number, UUID grnId, UUID vendorId, UUID siteId, LocalDate businessDate,
                               BigDecimal totalValue, UUID postedBy, List<LinePosted> lines) {
    }

    private final JdbcClient jdbc;
    private final GrnService grns;
    private final PurchaseReadModels readModels;
    private final DebitNoteService debitNotes;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public PurchaseReturnService(DataSource dataSource, GrnService grns, PurchaseReadModels readModels, DebitNoteService debitNotes,
                                 DocumentNumbers numbers, AuditWriter audit, OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.grns = grns;
        this.readModels = readModels;
        this.debitNotes = debitNotes;
        this.numbers = numbers;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public PurchaseReturn create(ReturnInput input, UUID actor) {
        jdbc.sql("SELECT id FROM grn WHERE id = :id FOR UPDATE").param("id", Sql.id(input.grnId())).query(byte[].class).optional()
                .orElseThrow(() -> ApiException.unprocessable(GRN_NOT_POSTED, "No GRN " + input.grnId()));
        Grn grn = grns.get(input.grnId());
        if (!"POSTED".equals(grn.status())) {
            throw ApiException.unprocessable(GRN_NOT_POSTED, "Only a posted GRN can be returned against");
        }
        Map<UUID, Line> lines = new HashMap<>();
        grn.lines().forEach(l -> lines.put(l.id(), l));
        Location site = readModels.site(grn.locationId());
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        UUID id = UuidV7.generate();
        String number = numbers.next(DOCUMENT_TYPE, site.id(), site.code(), today);
        List<LinePosted> posted = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        Map<UUID, BigDecimal> returnedNow = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (LineInput entry : input.lines()) {
            Line line = lines.get(entry.grnLineId());
            if (line == null) {
                throw ApiException.unprocessable(UNIT_INVALID, "Line " + entry.grnLineId() + " is not on GRN " + grn.number());
            }
            BigDecimal quantity;
            UUID unitRef = null;
            if (!line.units().isEmpty()) {
                Unit unit = line.units().stream().filter(u -> u.id().equals(entry.grnUnitId())).findFirst()
                        .orElseThrow(() -> ApiException.unprocessable(UNIT_INVALID, "Name a rejected unit of line " + line.lineNo()));
                if (unit.accepted() || unit.returned()) {
                    throw ApiException.unprocessable(UNIT_INVALID, "Unit " + unit.seq() + " of line " + line.lineNo()
                            + " was accepted or is already returned");
                }
                jdbc.sql("UPDATE grn_line_unit SET returned = TRUE WHERE id = :id").param("id", Sql.id(unit.id())).update();
                quantity = unit.quantity();
                unitRef = unit.id();
            } else {
                if (entry.quantity() == null || entry.quantity().signum() <= 0) {
                    throw ApiException.unprocessable(EXCEEDS_REJECTED, "Line " + line.lineNo() + ": enter the quantity to return");
                }
                quantity = entry.quantity();
            }
            BigDecimal already = line.returnedQuantity().add(returnedNow.getOrDefault(line.id(), BigDecimal.ZERO));
            if (already.add(quantity).compareTo(line.rejectedQuantity()) > 0) {
                throw ApiException.unprocessable(EXCEEDS_REJECTED, "Line " + line.lineNo() + ": only "
                        + plain(line.rejectedQuantity().subtract(already)) + " rejected " + line.stockUom() + " are left to return");
            }
            returnedNow.merge(line.id(), quantity, BigDecimal::add);
            BigDecimal amount = quantity.multiply(line.unitPrice()).setScale(2, RoundingMode.HALF_UP);
            total = total.add(amount);
            rows.add(new Object[] {line, unitRef, quantity});
            posted.add(new LinePosted(line.variantId(), unitRef, quantity, line.unitPrice()));
        }
        jdbc.sql("""
                INSERT INTO purchase_return (id, number, grn_id, vendor_id, location_id, return_date, reason, total_value, created_at, created_by)
                VALUES (:id, :number, :grn, :vendor, :location, :date, :reason, :total, :now, :actor)
                """).param("id", Sql.id(id)).param("number", number).param("grn", Sql.id(grn.id())).param("vendor", Sql.id(grn.vendorId()))
                .param("location", Sql.id(site.id())).param("date", Sql.date(today)).param("reason", input.reason().strip())
                .param("total", total).param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        int lineNo = 0;
        for (Object[] row : rows) {
            Line line = (Line) row[0];
            jdbc.sql("""
                    INSERT INTO purchase_return_line (id, return_id, line_no, grn_line_id, grn_unit_id, variant_id, quantity, unit_price)
                    VALUES (:id, :ret, :no, :line, :unit, :variant, :qty, :price)
                    """).param("id", Sql.id(UuidV7.generate())).param("ret", Sql.id(id)).param("no", ++lineNo)
                    .param("line", Sql.id(line.id())).param("unit", Sql.id((UUID) row[1])).param("variant", Sql.id(line.variantId()))
                    .param("qty", row[2]).param("price", line.unitPrice()).update();
        }
        returnedNow.forEach((lineId, qty) -> jdbc.sql("UPDATE grn_line SET returned_quantity = returned_quantity + :q WHERE id = :id")
                .param("q", qty).param("id", Sql.id(lineId)).update());
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("purchase_return", id, "CREATE", "PURCHASE_RETURN", input.reason().strip(), actor, site.id(),
                Map.of("number", number, "total", total), correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "purchase_return", id, site.id().toString(),
                new ReturnPosted(id, number, grn.id(), grn.vendorId(), site.id(), today, total, actor, posted)), correlationId);
        debitNotes.issue(grn.vendorId(), site.id(), "PURCHASE_RETURN", id, null, total, input.taxAmount(), "Return " + number, actor);
        return get(id);
    }

    private static final String SELECT = """
            SELECT r.*, g.number AS grn_number, v.name AS vendor_name, d.id AS debit_note_id, d.number AS debit_note_number
            FROM purchase_return r JOIN grn g ON g.id = r.grn_id JOIN rm_vendor v ON v.id = r.vendor_id
            LEFT JOIN debit_note d ON d.purchase_return_id = r.id
            """;

    private static PurchaseReturn header(ResultSet rs, int n) throws SQLException {
        return new PurchaseReturn(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "grn_id"), rs.getString("grn_number"),
                Sql.uuid(rs, "vendor_id"), rs.getString("vendor_name"), Sql.uuid(rs, "location_id"), Sql.date(rs, "return_date"),
                rs.getString("reason"), rs.getBigDecimal("total_value"), Sql.uuid(rs, "debit_note_id"), rs.getString("debit_note_number"),
                Sql.instant(rs, "created_at"), List.of());
    }

    @Transactional(readOnly = true)
    public PurchaseReturn get(UUID id) {
        PurchaseReturn h = jdbc.sql(SELECT + " WHERE r.id = :id").param("id", Sql.id(id)).query(PurchaseReturnService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No purchase return " + id));
        List<ReturnLine> lines = jdbc.sql("""
                SELECT l.*, v.sku FROM purchase_return_line l JOIN rm_variant v ON v.id = l.variant_id WHERE l.return_id = :id ORDER BY l.line_no
                """).param("id", Sql.id(id)).query((rs, n) -> new ReturnLine(Sql.uuid(rs, "id"), rs.getInt("line_no"),
                Sql.uuid(rs, "grn_line_id"), Sql.uuid(rs, "grn_unit_id"), Sql.uuid(rs, "variant_id"), rs.getString("sku"),
                rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"),
                rs.getBigDecimal("quantity").multiply(rs.getBigDecimal("unit_price")).setScale(2, RoundingMode.HALF_UP))).list();
        return new PurchaseReturn(h.id(), h.number(), h.grnId(), h.grnNumber(), h.vendorId(), h.vendorName(), h.locationId(), h.returnDate(),
                h.reason(), h.totalValue(), h.debitNoteId(), h.debitNoteNumber(), h.createdAt(), lines);
    }

    @Transactional(readOnly = true)
    public PageResult<PurchaseReturn> list(UUID vendorId, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (vendorId != null) {
            where.append(" AND r.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND r.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM purchase_return r" + where).params(params).query(Long.class).single();
        List<PurchaseReturn> rows = jdbc.sql(SELECT + where + " ORDER BY r.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(PurchaseReturnService::header).list();
        return PageResult.of(rows, page, size, total);
    }
}
