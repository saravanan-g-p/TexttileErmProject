package com.saravanan.erp.purchase.returns;

import static com.saravanan.erp.purchase.support.Texts.blankToNull;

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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Debit notes: claims on a vendor that reduce what is owed. One is written for every purchase return, and
 * others are typed for price differences, shortages and faulty goods. Each publishes
 * {@code purchase.debit-note.posted.v1} for the vendor ledger. [PENDING-P2] The tax amount is typed.
 */
@Service
public class DebitNoteService {

    public static final String NOT_FOUND = "DEBIT_NOTE_NOT_FOUND";
    public static final String ZERO_TOTAL = "DEBIT_NOTE_ZERO_TOTAL";
    public static final String DOCUMENT_TYPE = "DN";
    public static final String EVENT_TYPE = "purchase.debit-note.posted";

    public record DebitNote(UUID id, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId,
                            LocalDate noteDate, UUID purchaseReturnId, UUID invoiceId, String reasonCode, String remarks,
                            BigDecimal amount, BigDecimal taxAmount, BigDecimal total, Instant createdAt) {
    }

    public record DebitNotePosted(UUID debitNoteId, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId,
                                  LocalDate noteDate, String reasonCode, UUID invoiceId, BigDecimal amount, BigDecimal taxAmount,
                                  BigDecimal total) {
    }

    private final JdbcClient jdbc;
    private final PurchaseReadModels readModels;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public DebitNoteService(DataSource dataSource, PurchaseReadModels readModels, DocumentNumbers numbers, AuditWriter audit,
                            OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.numbers = numbers;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public DebitNote issue(UUID vendorId, UUID locationId, String reasonCode, UUID purchaseReturnId, UUID invoiceId, BigDecimal amount,
                           BigDecimal taxAmount, String remarks, UUID actor) {
        Vendor vendor = readModels.vendor(vendorId);
        Location site = readModels.site(locationId);
        BigDecimal net = amount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal tax = (taxAmount == null ? BigDecimal.ZERO : taxAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = net.add(tax);
        if (total.signum() <= 0) {
            throw ApiException.unprocessable(ZERO_TOTAL, "A debit note needs an amount");
        }
        if (invoiceId != null && jdbc.sql("SELECT COUNT(*) FROM vendor_invoice WHERE id = :id AND vendor_id = :v AND status = 'POSTED'")
                .param("id", Sql.id(invoiceId)).param("v", Sql.id(vendorId)).query(Long.class).single() == 0) {
            throw ApiException.unprocessable("INVOICE_NOT_FOUND", "No posted invoice of this vendor " + invoiceId);
        }
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        String number = numbers.next(DOCUMENT_TYPE, site.id(), site.code(), today);
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO debit_note (id, number, vendor_id, location_id, note_date, purchase_return_id, invoice_id, reason_code, remarks,
                    amount, tax_amount, total, created_at, created_by)
                VALUES (:id, :number, :vendor, :location, :date, :ret, :inv, :reason, :remarks, :amount, :tax, :total, :now, :actor)
                """).param("id", Sql.id(id)).param("number", number).param("vendor", Sql.id(vendorId)).param("location", Sql.id(site.id()))
                .param("date", Sql.date(today)).param("ret", Sql.id(purchaseReturnId)).param("inv", Sql.id(invoiceId))
                .param("reason", reasonCode).param("remarks", blankToNull(remarks)).param("amount", net).param("tax", tax)
                .param("total", total).param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("debit_note", id, "CREATE", reasonCode, blankToNull(remarks), actor, site.id(),
                Map.of("number", number, "total", total), correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "debit_note", id, vendorId.toString(), new DebitNotePosted(id, number, vendorId,
                vendor.code(), vendor.name(), site.id(), today, reasonCode, invoiceId, net, tax, total)), correlationId);
        return get(id);
    }

    private static final String SELECT = """
            SELECT d.*, v.code AS vendor_code, v.name AS vendor_name FROM debit_note d JOIN rm_vendor v ON v.id = d.vendor_id
            """;

    private static DebitNote map(ResultSet rs, int n) throws SQLException {
        return new DebitNote(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "vendor_id"), rs.getString("vendor_code"),
                rs.getString("vendor_name"), Sql.uuid(rs, "location_id"), Sql.date(rs, "note_date"), Sql.uuid(rs, "purchase_return_id"),
                Sql.uuid(rs, "invoice_id"), rs.getString("reason_code"), rs.getString("remarks"), rs.getBigDecimal("amount"),
                rs.getBigDecimal("tax_amount"), rs.getBigDecimal("total"), Sql.instant(rs, "created_at"));
    }

    @Transactional(readOnly = true)
    public DebitNote get(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.id = :id").param("id", Sql.id(id)).query(DebitNoteService::map).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No debit note " + id));
    }

    @Transactional(readOnly = true)
    public PageResult<DebitNote> list(UUID vendorId, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (vendorId != null) {
            where.append(" AND d.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND d.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM debit_note d" + where).params(params).query(Long.class).single();
        List<DebitNote> rows = jdbc.sql(SELECT + where + " ORDER BY d.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(DebitNoteService::map).list();
        return PageResult.of(rows, page, size, total);
    }
}
