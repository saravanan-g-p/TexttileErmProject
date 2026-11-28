package com.saravanan.erp.inventorysales.pos;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Location;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Returns at the counter against a bill (Phase 3, Section 7.2). Goods come back into the returning site's
 * stock at the cost they left at; the refund is the net amount paid per unit, as cash or as a credit note
 * that later pays for a bill. Any site may take a return of a bill from another site.
 */
@Service
public class SalesReturnService {

    public static final String NOT_FOUND = "SALES_RETURN_NOT_FOUND";
    public static final String BAD_LINE = "SALES_RETURN_LINE_INVALID";
    public static final String BILL_CANCELLED = "SALES_RETURN_BILL_CANCELLED";
    public static final String CREDIT_NOTE_NOT_FOUND = "CREDIT_NOTE_NOT_FOUND";
    public static final String DOCUMENT_TYPE = "SRN";
    public static final String CREDIT_NOTE_TYPE = "CN";
    public static final String EVENT_TYPE = "sales.return.posted";

    public record LineInput(UUID billLineId, BigDecimal quantity) {
    }

    public record ReturnInput(UUID billId, UUID locationId, String reason, String refundMode, List<LineInput> lines) {
    }

    public record ReturnLine(UUID billLineId, String sku, BigDecimal quantity, BigDecimal amount) {
    }

    public record SalesReturn(UUID id, String number, UUID billId, String billNumber, UUID locationId, LocalDate businessDate, String reason,
                              String refundMode, BigDecimal amount, String creditNoteNumber, Instant createdAt, List<ReturnLine> lines) {
    }

    public record CreditNote(UUID id, String number, UUID locationId, UUID customerId, LocalDate issueDate, BigDecimal amount,
                             BigDecimal balance, String status) {
    }

    public record ReturnPosted(UUID returnId, String number, UUID billId, UUID locationId, LocalDate businessDate, String refundMode,
                               BigDecimal amount, BigDecimal costValue, UUID creditNoteId) {
    }

    private final JdbcClient jdbc;
    private final ReadModels readModels;
    private final StockPosting posting;
    private final DocumentNumbers numbers;
    private final IdempotencyService idempotency;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final PosDays days;
    private final Clock clock;

    public SalesReturnService(DataSource dataSource, ReadModels readModels, StockPosting posting, DocumentNumbers numbers,
                              IdempotencyService idempotency, AuditWriter audit, OutboxWriter outbox, PosDays days, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.posting = posting;
        this.numbers = numbers;
        this.idempotency = idempotency;
        this.audit = audit;
        this.outbox = outbox;
        this.days = days;
        this.clock = clock;
    }

    @Transactional
    public SalesReturn createOnce(String key, ReturnInput input, UUID actor) {
        return idempotency.execute("sales.return", key, input, SalesReturn.class, () -> create(input, actor));
    }

    private SalesReturn create(ReturnInput input, UUID actor) {
        Location site = readModels.stockLocation(input.locationId());
        if (!site.isSite()) {
            throw ApiException.unprocessable(BillService.NOT_A_SITE, "Take returns at a site");
        }
        Object[] bill = jdbc.sql("SELECT status, customer_id, number FROM bill WHERE id = :id FOR UPDATE").param("id", Sql.id(input.billId()))
                .query((rs, n) -> new Object[] {rs.getString(1), Sql.uuid(rs, "customer_id"), rs.getString(3)}).optional()
                .orElseThrow(() -> ApiException.notFound(BillService.NOT_FOUND, "No bill " + input.billId()));
        if (!"FINALIZED".equals(bill[0])) {
            throw ApiException.conflict(BILL_CANCELLED, "The bill is cancelled");
        }
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        days.requireOpen(site.id(), today);
        UUID id = UuidV7.generate();
        String number = numbers.next(DOCUMENT_TYPE, site.id(), site.code(), today);
        List<Movement> movements = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        BigDecimal amount = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        Map<UUID, BigDecimal> taken = new HashMap<>();
        for (LineInput entry : input.lines()) {
            Object[] line = jdbc.sql("""
                    SELECT variant_id, stock_unit_id, quantity, returned_quantity, net_amount, unit_cost FROM bill_line
                    WHERE id = :id AND bill_id = :bill
                    """).param("id", Sql.id(entry.billLineId())).param("bill", Sql.id(input.billId()))
                    .query((rs, n) -> new Object[] {Sql.uuid(rs, "variant_id"), Sql.uuid(rs, "stock_unit_id"), rs.getBigDecimal("quantity"),
                            rs.getBigDecimal("returned_quantity"), rs.getBigDecimal("net_amount"), rs.getBigDecimal("unit_cost")})
                    .optional().orElseThrow(() -> ApiException.unprocessable(BAD_LINE, "Line " + entry.billLineId() + " is not on this bill"));
            BigDecimal sold = (BigDecimal) line[2];
            BigDecimal already = ((BigDecimal) line[3]).add(taken.getOrDefault(entry.billLineId(), BigDecimal.ZERO));
            if (already.add(entry.quantity()).compareTo(sold) > 0) {
                throw ApiException.unprocessable(BAD_LINE, "Only " + sold.subtract(already).stripTrailingZeros().toPlainString() + " can be returned on this line");
            }
            taken.merge(entry.billLineId(), entry.quantity(), BigDecimal::add);
            BigDecimal lineAmount = ((BigDecimal) line[4]).multiply(entry.quantity()).divide(sold, 2, RoundingMode.HALF_UP);
            amount = amount.add(lineAmount);
            cost = cost.add(((BigDecimal) line[5]).multiply(entry.quantity()));
            movements.add(new Movement(MovementType.SALE_RETURN, site.id(), (UUID) line[0], (UUID) line[1], entry.quantity(), (BigDecimal) line[5]));
            rows.add(new Object[] {entry.billLineId(), entry.quantity(), lineAmount});
        }
        posting.post(new Posting("SALES_RETURN", id, number, today, null, actor, movements));
        jdbc.sql("""
                INSERT INTO sales_return (id, number, bill_id, location_id, business_date, reason, refund_mode, amount, created_at, created_by)
                VALUES (:id, :number, :bill, :location, :date, :reason, :mode, :amount, :now, :actor)
                """).param("id", Sql.id(id)).param("number", number).param("bill", Sql.id(input.billId())).param("location", Sql.id(site.id()))
                .param("date", Sql.date(today)).param("reason", input.reason().strip()).param("mode", input.refundMode()).param("amount", amount)
                .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        for (Object[] row : rows) {
            jdbc.sql("INSERT INTO sales_return_line (id, return_id, bill_line_id, quantity, amount) VALUES (:id, :ret, :line, :qty, :amount)")
                    .param("id", Sql.id(UuidV7.generate())).param("ret", Sql.id(id)).param("line", Sql.id((UUID) row[0])).param("qty", row[1])
                    .param("amount", row[2]).update();
        }
        taken.forEach((lineId, qty) -> jdbc.sql("UPDATE bill_line SET returned_quantity = returned_quantity + :q WHERE id = :id")
                .param("q", qty).param("id", Sql.id(lineId)).update());
        UUID creditNoteId = null;
        if ("CREDIT_NOTE".equals(input.refundMode()) && amount.signum() > 0) {
            creditNoteId = UuidV7.generate();
            String noteNumber = numbers.next(CREDIT_NOTE_TYPE, site.id(), site.code(), today);
            jdbc.sql("""
                    INSERT INTO credit_note (id, number, location_id, customer_id, sales_return_id, issue_date, amount, balance, status, created_at,
                        created_by, updated_at)
                    VALUES (:id, :number, :location, :customer, :ret, :date, :amount, :amount, 'OPEN', :now, :actor, :now)
                    """).param("id", Sql.id(creditNoteId)).param("number", noteNumber).param("location", Sql.id(site.id()))
                    .param("customer", Sql.id((UUID) bill[1])).param("ret", Sql.id(id)).param("date", Sql.date(today)).param("amount", amount)
                    .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        }
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("sales_return", id, "CREATE", input.refundMode(), input.reason().strip(), actor, site.id(),
                Map.of("number", number, "bill", bill[2], "amount", amount), correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "sales_return", id, site.id().toString(), new ReturnPosted(id, number, input.billId(),
                site.id(), today, input.refundMode(), amount, cost.setScale(2, RoundingMode.HALF_UP), creditNoteId)), correlationId);
        return get(id);
    }

    private static final String SELECT = """
            SELECT r.*, b.number AS bill_number, c.number AS credit_note_number FROM sales_return r JOIN bill b ON b.id = r.bill_id
            LEFT JOIN credit_note c ON c.sales_return_id = r.id
            """;

    private static SalesReturn header(ResultSet rs, int n) throws SQLException {
        return new SalesReturn(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "bill_id"), rs.getString("bill_number"),
                Sql.uuid(rs, "location_id"), Sql.date(rs, "business_date"), rs.getString("reason"), rs.getString("refund_mode"),
                rs.getBigDecimal("amount"), rs.getString("credit_note_number"), Sql.instant(rs, "created_at"), List.of());
    }

    @Transactional(readOnly = true)
    public SalesReturn get(UUID id) {
        SalesReturn h = jdbc.sql(SELECT + " WHERE r.id = :id").param("id", Sql.id(id)).query(SalesReturnService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No sales return " + id));
        List<ReturnLine> lines = jdbc.sql("""
                SELECT r.bill_line_id, v.sku, r.quantity, r.amount FROM sales_return_line r JOIN bill_line l ON l.id = r.bill_line_id
                JOIN rm_variant v ON v.id = l.variant_id WHERE r.return_id = :id
                """).param("id", Sql.id(id)).query((rs, n) -> new ReturnLine(Sql.uuid(rs, "bill_line_id"), rs.getString("sku"),
                rs.getBigDecimal("quantity"), rs.getBigDecimal("amount"))).list();
        return new SalesReturn(h.id(), h.number(), h.billId(), h.billNumber(), h.locationId(), h.businessDate(), h.reason(), h.refundMode(),
                h.amount(), h.creditNoteNumber(), h.createdAt(), lines);
    }

    @Transactional(readOnly = true)
    public PageResult<SalesReturn> list(UUID locationId, LocalDate from, LocalDate to, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            where.append(" AND r.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (from != null) {
            where.append(" AND r.business_date >= :from");
            params.put("from", Sql.date(from));
        }
        if (to != null) {
            where.append(" AND r.business_date <= :to");
            params.put("to", Sql.date(to));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND r.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM sales_return r" + where).params(params).query(Long.class).single();
        List<SalesReturn> rows = jdbc.sql(SELECT + where + " ORDER BY r.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(SalesReturnService::header).list();
        return PageResult.of(rows, page, size, total);
    }

    @Transactional(readOnly = true)
    public CreditNote creditNote(String number) {
        return jdbc.sql("SELECT * FROM credit_note WHERE number = :n").param("n", number)
                .query((rs, n) -> new CreditNote(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "location_id"),
                        Sql.uuid(rs, "customer_id"), Sql.date(rs, "issue_date"), rs.getBigDecimal("amount"), rs.getBigDecimal("balance"),
                        rs.getString("status")))
                .optional().orElseThrow(() -> ApiException.notFound(CREDIT_NOTE_NOT_FOUND, "No credit note " + number));
    }
}
