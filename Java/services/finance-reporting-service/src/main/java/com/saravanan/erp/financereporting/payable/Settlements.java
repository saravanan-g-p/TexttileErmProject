package com.saravanan.erp.financereporting.payable;

import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sets payments and debit notes against a vendor's invoices. Every operation first locks the vendor's open
 * invoices in id order ({@link #lockVendor}), so two settlements for one vendor run one after the other and
 * cannot deadlock or over-settle an invoice.
 */
@Component
public class Settlements {

    public static final String PAYMENT = "PAYMENT";
    public static final String DEBIT_NOTE = "DEBIT_NOTE";

    private final JdbcClient jdbc;
    private final Clock clock;

    public Settlements(DataSource dataSource, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.clock = clock;
    }

    /** Locks the vendor's invoices that are still open. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockVendor(UUID vendorId) {
        jdbc.sql("SELECT id FROM payable_invoice WHERE vendor_id = :vendor AND settled_amount < total ORDER BY id FOR UPDATE")
                .param("vendor", Sql.id(vendorId)).query(byte[].class).list();
    }

    /** What is still owed on an invoice of this vendor, or null when the vendor has no such invoice. */
    public BigDecimal outstanding(UUID vendorId, UUID invoiceId) {
        return jdbc.sql("SELECT total - settled_amount FROM payable_invoice WHERE id = :id AND vendor_id = :vendor")
                .param("id", Sql.id(invoiceId)).param("vendor", Sql.id(vendorId)).query(BigDecimal.class).optional().orElse(null);
    }

    /** Settles up to {@code max} of one invoice. Returns what was applied. */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal settle(UUID invoiceId, String sourceType, UUID sourceId, BigDecimal max) {
        BigDecimal open = jdbc.sql("SELECT total - settled_amount FROM payable_invoice WHERE id = :id FOR UPDATE").param("id", Sql.id(invoiceId))
                .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
        BigDecimal applied = open.min(max);
        if (applied.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        jdbc.sql("UPDATE payable_invoice SET settled_amount = settled_amount + :amount WHERE id = :id")
                .param("amount", applied).param("id", Sql.id(invoiceId)).update();
        jdbc.sql("""
                INSERT INTO vendor_settlement (id, invoice_id, source_type, source_id, amount, created_at)
                VALUES (:id, :invoice, :type, :source, :amount, :now)
                """).param("id", Sql.id(UuidV7.generate())).param("invoice", Sql.id(invoiceId)).param("type", sourceType)
                .param("source", Sql.id(sourceId)).param("amount", applied).param("now", Sql.ts(clock.instant())).update();
        return applied;
    }

    /** Settles the vendor's oldest-due invoices first. Returns what is left of {@code amount}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal settleOldest(UUID vendorId, String sourceType, UUID sourceId, BigDecimal amount) {
        List<UUID> open = jdbc.sql("""
                SELECT id FROM payable_invoice WHERE vendor_id = :vendor AND settled_amount < total ORDER BY due_date, invoice_date, id
                """).param("vendor", Sql.id(vendorId)).query((rs, n) -> Sql.uuid(rs, "id")).list();
        BigDecimal left = amount;
        for (UUID invoice : open) {
            if (left.signum() <= 0) {
                break;
            }
            left = left.subtract(settle(invoice, sourceType, sourceId, left));
        }
        return left;
    }

    /** Undoes every settlement made from a source, as when a payment is cancelled. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(String sourceType, UUID sourceId) {
        record Row(UUID invoice, BigDecimal amount) {
        }
        List<Row> rows = jdbc.sql("SELECT invoice_id, amount FROM vendor_settlement WHERE source_type = :type AND source_id = :source")
                .param("type", sourceType).param("source", Sql.id(sourceId))
                .query((rs, n) -> new Row(Sql.uuid(rs, "invoice_id"), rs.getBigDecimal("amount"))).list();
        for (Row row : rows) {
            jdbc.sql("UPDATE payable_invoice SET settled_amount = settled_amount - :amount WHERE id = :id")
                    .param("amount", row.amount()).param("id", Sql.id(row.invoice())).update();
        }
        jdbc.sql("DELETE FROM vendor_settlement WHERE source_type = :type AND source_id = :source")
                .param("type", sourceType).param("source", Sql.id(sourceId)).update();
    }

    /**
     * Uses the vendor's unallocated debit notes and payments, oldest first, against open invoices, oldest due
     * first. Runs when an invoice arrives and on request. [PROVISIONAL] automatic application of credits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal applyCredits(UUID vendorId) {
        lockVendor(vendorId);
        record Credit(String type, UUID id, BigDecimal amount, java.time.LocalDate date, java.time.Instant createdAt) {
        }
        java.util.ArrayList<Credit> credits = new java.util.ArrayList<>(jdbc.sql("""
                SELECT id, unallocated_amount, note_date, created_at FROM payable_debit_note
                WHERE vendor_id = :vendor AND unallocated_amount > 0 ORDER BY id FOR UPDATE
                """).param("vendor", Sql.id(vendorId))
                .query((rs, n) -> new Credit(DEBIT_NOTE, Sql.uuid(rs, "id"), rs.getBigDecimal(2), Sql.date(rs, "note_date"),
                        Sql.instant(rs, "created_at"))).list());
        credits.addAll(jdbc.sql("""
                SELECT id, unallocated_amount, payment_date, created_at FROM vendor_payment
                WHERE vendor_id = :vendor AND status = 'POSTED' AND unallocated_amount > 0 ORDER BY id FOR UPDATE
                """).param("vendor", Sql.id(vendorId))
                .query((rs, n) -> new Credit(PAYMENT, Sql.uuid(rs, "id"), rs.getBigDecimal(2), Sql.date(rs, "payment_date"),
                        Sql.instant(rs, "created_at"))).list());
        credits.sort(java.util.Comparator.comparing(Credit::date).thenComparing(Credit::createdAt));
        BigDecimal applied = BigDecimal.ZERO;
        for (Credit credit : credits) {
            BigDecimal left = settleOldest(vendorId, credit.type(), credit.id(), credit.amount());
            BigDecimal used = credit.amount().subtract(left);
            if (used.signum() == 0) {
                break;
            }
            applied = applied.add(used);
            String table = DEBIT_NOTE.equals(credit.type()) ? "payable_debit_note" : "vendor_payment";
            jdbc.sql("UPDATE " + table + " SET unallocated_amount = unallocated_amount - :used WHERE id = :id")
                    .param("used", used).param("id", Sql.id(credit.id())).update();
        }
        return applied;
    }
}
