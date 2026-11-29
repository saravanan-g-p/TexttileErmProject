package com.saravanan.erp.financereporting.payable;

import static com.saravanan.erp.financereporting.readmodel.FinanceReadModelHandlers.handler;

import com.saravanan.erp.financereporting.support.FinanceProperties;
import com.saravanan.erp.financereporting.voucher.Vouchers;
import com.saravanan.erp.financereporting.voucher.Vouchers.Line;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds the payables side from purchasing events: a posted vendor invoice becomes an open payable, a credit on
 * the vendor ledger and a purchase voucher; a debit note becomes a debit on the ledger, a debit note voucher,
 * and is set against its invoice when it names one. Each event is applied once (processed_event).
 */
@Configuration
public class PayableHandlers {

    public record InvoicePosted(UUID invoiceId, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId,
                                String vendorInvoiceNo, LocalDate invoiceDate, LocalDate dueDate, BigDecimal taxableAmount,
                                BigDecimal taxAmount, BigDecimal otherCharges, BigDecimal total) {
    }

    public record DebitNotePosted(UUID debitNoteId, String number, UUID vendorId, String vendorCode, String vendorName, UUID locationId,
                                  LocalDate noteDate, String reasonCode, UUID invoiceId, BigDecimal amount, BigDecimal taxAmount,
                                  BigDecimal total) {
    }

    @Bean
    EventHandler financeInvoiceHandler(DataSource dataSource, ObjectMapper json, Clock clock, Settlements settlements, Vouchers vouchers,
                                       FinanceProperties properties) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("purchase.invoice.posted", "FinanceInvoiceHandler", event -> {
            InvoicePosted i = event.dataAs(json, InvoicePosted.class);
            LocalDate due = i.dueDate() != null ? i.dueDate() : i.invoiceDate();
            jdbc.sql("""
                    INSERT INTO payable_invoice (id, number, vendor_id, location_id, vendor_invoice_no, invoice_date, due_date, taxable_amount,
                        tax_amount, other_charges, total, settled_amount, created_at)
                    VALUES (:id, :number, :vendor, :location, :vno, :date, :due, :taxable, :tax, :other, :total, 0, :now)
                    """).param("id", Sql.id(i.invoiceId())).param("number", i.number()).param("vendor", Sql.id(i.vendorId()))
                    .param("location", Sql.id(i.locationId())).param("vno", i.vendorInvoiceNo()).param("date", Sql.date(i.invoiceDate()))
                    .param("due", Sql.date(due)).param("taxable", i.taxableAmount()).param("tax", i.taxAmount())
                    .param("other", i.otherCharges()).param("total", i.total()).param("now", Sql.ts(clock.instant())).update();
            ledger(jdbc, clock, i.vendorId(), i.locationId(), i.invoiceDate(), due, "INVOICE", i.invoiceId(), i.number(), i.vendorInvoiceNo(),
                    BigDecimal.ZERO, i.total());
            BigDecimal tax = i.taxAmount();
            BigDecimal other = i.otherCharges();
            vouchers.write(Vouchers.Type.PURCHASE, i.invoiceDate(), i.locationId(), i.invoiceId(), i.number(), i.vendorCode(),
                    "Purchase invoice " + i.vendorInvoiceNo() + " from " + i.vendorName(), List.of(
                            Line.debit(properties.ledger("purchases"), null, i.total().subtract(tax).subtract(other)),
                            Line.debit(properties.ledger("input-tax"), null, tax),
                            Line.debit(properties.ledger("purchase-expenses"), null, other),
                            Line.credit(properties.ledger("creditors"), i.vendorCode(), i.total())));
            settlements.applyCredits(i.vendorId());
        });
    }

    @Bean
    EventHandler financeDebitNoteHandler(DataSource dataSource, ObjectMapper json, Clock clock, Settlements settlements, Vouchers vouchers,
                                         FinanceProperties properties) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("purchase.debit-note.posted", "FinanceDebitNoteHandler", event -> {
            DebitNotePosted d = event.dataAs(json, DebitNotePosted.class);
            settlements.lockVendor(d.vendorId());
            BigDecimal applied = BigDecimal.ZERO;
            if (d.invoiceId() != null && settlements.outstanding(d.vendorId(), d.invoiceId()) != null) {
                applied = settlements.settle(d.invoiceId(), Settlements.DEBIT_NOTE, d.debitNoteId(), d.total());
            }
            jdbc.sql("""
                    INSERT INTO payable_debit_note (id, number, vendor_id, location_id, note_date, reason_code, invoice_id, amount, tax_amount,
                        total, unallocated_amount, created_at)
                    VALUES (:id, :number, :vendor, :location, :date, :reason, :invoice, :amount, :tax, :total, :left, :now)
                    """).param("id", Sql.id(d.debitNoteId())).param("number", d.number()).param("vendor", Sql.id(d.vendorId()))
                    .param("location", Sql.id(d.locationId())).param("date", Sql.date(d.noteDate())).param("reason", d.reasonCode())
                    .param("invoice", Sql.id(d.invoiceId())).param("amount", d.amount()).param("tax", d.taxAmount()).param("total", d.total())
                    .param("left", d.total().subtract(applied)).param("now", Sql.ts(clock.instant())).update();
            ledger(jdbc, clock, d.vendorId(), d.locationId(), d.noteDate(), null, "DEBIT_NOTE", d.debitNoteId(), d.number(), d.reasonCode(),
                    d.total(), BigDecimal.ZERO);
            vouchers.write(Vouchers.Type.DEBIT_NOTE, d.noteDate(), d.locationId(), d.debitNoteId(), d.number(), d.vendorCode(),
                    "Debit note to " + d.vendorName() + " (" + d.reasonCode() + ")", List.of(
                            Line.debit(properties.ledger("creditors"), d.vendorCode(), d.total()),
                            Line.credit(properties.ledger("purchase-returns"), null, d.amount()),
                            Line.credit(properties.ledger("input-tax"), null, d.taxAmount())));
            settlements.applyCredits(d.vendorId());
        });
    }

    /** Appends a vendor ledger row. A replayed document is ignored by the unique (type, source) key. */
    static void ledger(JdbcClient jdbc, Clock clock, UUID vendorId, UUID locationId, LocalDate date, LocalDate due, String type, UUID sourceId,
                       String number, String reference, BigDecimal debit, BigDecimal credit) {
        jdbc.sql("""
                INSERT IGNORE INTO vendor_ledger_entry (id, vendor_id, location_id, entry_date, due_date, entry_type, source_id, document_number,
                    reference, debit, credit, created_at)
                VALUES (:id, :vendor, :location, :date, :due, :type, :source, :number, :reference, :debit, :credit, :now)
                """).param("id", Sql.id(UuidV7.generate())).param("vendor", Sql.id(vendorId)).param("location", Sql.id(locationId))
                .param("date", Sql.date(date)).param("due", due == null ? null : Sql.date(due)).param("type", type)
                .param("source", Sql.id(sourceId)).param("number", number)
                .param("reference", reference == null ? null : reference.length() > 60 ? reference.substring(0, 60) : reference)
                .param("debit", debit).param("credit", credit).param("now", Sql.ts(clock.instant())).update();
    }
}
