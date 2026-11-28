package com.saravanan.erp.inventorysales.pos;

import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The POS business day of a site. Bills and returns take a shared lock on the day row, so day close (which
 * takes an exclusive lock) waits for them and none can slip in after the totals are taken.
 */
@Service
public class PosDays {

    public static final String ALREADY_CLOSED = "POS_DAY_ALREADY_CLOSED";
    public static final String EVENT_CLOSED = "sales.day.closed";

    public record MethodTotal(String methodCode, BigDecimal amount) {
    }

    public record DaySummary(UUID locationId, LocalDate businessDate, String status, long billCount, long cancelledCount,
                             BigDecimal grossSales, BigDecimal discounts, BigDecimal roundOff, BigDecimal netSales, BigDecimal costOfSales,
                             long returnCount, BigDecimal returns, BigDecimal cashRefunds, BigDecimal creditNotesIssued,
                             List<MethodTotal> payments, BigDecimal cashInHand, Instant closedAt) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public PosDays(DataSource dataSource, ObjectMapper json, AuditWriter audit, OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.json = json;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    /** Opens the day if needed and refuses when it is closed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireOpen(UUID locationId, LocalDate date) {
        jdbc.sql("INSERT IGNORE INTO pos_day (location_id, business_date, status, opened_at) VALUES (:l, :d, 'OPEN', :now)")
                .param("l", Sql.id(locationId)).param("d", Sql.date(date)).param("now", Sql.ts(clock.instant())).update();
        String status = jdbc.sql("SELECT status FROM pos_day WHERE location_id = :l AND business_date = :d FOR SHARE")
                .param("l", Sql.id(locationId)).param("d", Sql.date(date)).query(String.class).single();
        if ("CLOSED".equals(status)) {
            throw ApiException.conflict(BillService.DAY_CLOSED, "The day " + date + " is closed at this site");
        }
    }

    @Transactional(readOnly = true)
    public DaySummary summary(UUID locationId, LocalDate date) {
        String status = jdbc.sql("SELECT status FROM pos_day WHERE location_id = :l AND business_date = :d").param("l", Sql.id(locationId))
                .param("d", Sql.date(date)).query(String.class).optional().orElse("OPEN");
        Instant closedAt = jdbc.sql("SELECT closed_at FROM pos_day WHERE location_id = :l AND business_date = :d").param("l", Sql.id(locationId))
                .param("d", Sql.date(date)).query((rs, n) -> Sql.instant(rs, "closed_at")).optional().orElse(null);
        Object[] bills = jdbc.sql("""
                SELECT COUNT(*), COALESCE(SUM(gross_amount), 0), COALESCE(SUM(discount_amount), 0), COALESCE(SUM(round_off), 0),
                    COALESCE(SUM(total), 0), COALESCE(SUM(cost_value), 0), COALESCE(SUM(change_given), 0)
                FROM bill WHERE location_id = :l AND business_date = :d AND status = 'FINALIZED'
                """).param("l", Sql.id(locationId)).param("d", Sql.date(date)).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2),
                rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7)}).single();
        long cancelled = jdbc.sql("SELECT COUNT(*) FROM bill WHERE location_id = :l AND business_date = :d AND status = 'CANCELLED'")
                .param("l", Sql.id(locationId)).param("d", Sql.date(date)).query(Long.class).single();
        Object[] returns = jdbc.sql("""
                SELECT COUNT(*), COALESCE(SUM(amount), 0), COALESCE(SUM(CASE WHEN refund_mode = 'CASH' THEN amount ELSE 0 END), 0),
                    COALESCE(SUM(CASE WHEN refund_mode = 'CREDIT_NOTE' THEN amount ELSE 0 END), 0)
                FROM sales_return WHERE location_id = :l AND business_date = :d
                """).param("l", Sql.id(locationId)).param("d", Sql.date(date)).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2),
                rs.getBigDecimal(3), rs.getBigDecimal(4)}).single();
        List<MethodTotal> payments = jdbc.sql("""
                SELECT p.method_code, SUM(p.amount) FROM bill_payment p JOIN bill b ON b.id = p.bill_id
                WHERE b.location_id = :l AND b.business_date = :d AND b.status = 'FINALIZED' GROUP BY p.method_code ORDER BY p.method_code
                """).param("l", Sql.id(locationId)).param("d", Sql.date(date)).query((rs, n) -> new MethodTotal(rs.getString(1), rs.getBigDecimal(2))).list();
        BigDecimal cashTaken = payments.stream().filter(p -> "CASH".equals(p.methodCode())).map(MethodTotal::amount).findFirst().orElse(BigDecimal.ZERO);
        BigDecimal cashInHand = cashTaken.subtract((BigDecimal) bills[6]).subtract((BigDecimal) returns[2]);
        return new DaySummary(locationId, date, status, (Long) bills[0], cancelled, (BigDecimal) bills[1], (BigDecimal) bills[2], (BigDecimal) bills[3],
                (BigDecimal) bills[4], (BigDecimal) bills[5], (Long) returns[0], (BigDecimal) returns[1], (BigDecimal) returns[2],
                (BigDecimal) returns[3], payments, cashInHand, closedAt);
    }

    @Transactional
    public DaySummary close(UUID locationId, LocalDate date, UUID actor) {
        Instant now = clock.instant();
        jdbc.sql("INSERT IGNORE INTO pos_day (location_id, business_date, status, opened_at) VALUES (:l, :d, 'OPEN', :now)")
                .param("l", Sql.id(locationId)).param("d", Sql.date(date)).param("now", Sql.ts(now)).update();
        String status = jdbc.sql("SELECT status FROM pos_day WHERE location_id = :l AND business_date = :d FOR UPDATE")
                .param("l", Sql.id(locationId)).param("d", Sql.date(date)).query(String.class).single();
        if ("CLOSED".equals(status)) {
            throw ApiException.conflict(ALREADY_CLOSED, "The day " + date + " is already closed");
        }
        DaySummary summary = summary(locationId, date);
        jdbc.sql("""
                UPDATE pos_day SET status = 'CLOSED', closed_by = :actor, closed_at = :now, summary = CAST(:summary AS JSON)
                WHERE location_id = :l AND business_date = :d
                """).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("summary", json.writeValueAsString(summary))
                .param("l", Sql.id(locationId)).param("d", Sql.date(date)).update();
        DaySummary closed = summary(locationId, date);
        String correlationId = CorrelationId.current();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("businessDate", date.toString());
        fields.put("netSales", closed.netSales());
        audit.record(new AuditEntry("pos_day", locationId, "CLOSE", null, null, actor, locationId, fields, correlationId));
        outbox.append(new OutboxEvent(EVENT_CLOSED, 1, "pos_day", locationId, locationId.toString(), closed), correlationId);
        return closed;
    }
}
