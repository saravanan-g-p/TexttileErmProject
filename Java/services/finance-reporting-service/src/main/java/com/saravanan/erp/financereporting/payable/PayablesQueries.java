package com.saravanan.erp.financereporting.payable;

import com.saravanan.erp.financereporting.readmodel.FinanceReadModels;
import com.saravanan.erp.financereporting.readmodel.FinanceReadModels.Vendor;
import com.saravanan.erp.financereporting.support.FinanceProperties;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.PageResult;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Read side of payables: vendor balances, the vendor ledger with running balance, open invoices and ageing.
 * A user limited to some locations sees only the entries of those locations ({@code scope}; null is all).
 */
@Component
public class PayablesQueries {

    public record Balance(UUID vendorId, String vendorCode, String vendorName, BigDecimal invoiced, BigDecimal paidAndAdjusted,
                          BigDecimal balance, BigDecimal overdue) {
    }

    public record LedgerRow(LocalDate entryDate, String entryType, String documentNumber, String reference, LocalDate dueDate,
                            BigDecimal debit, BigDecimal credit, BigDecimal balance) {
    }

    public record Ledger(UUID vendorId, String vendorCode, String vendorName, LocalDate from, LocalDate to, BigDecimal openingBalance,
                         BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closingBalance, List<LedgerRow> entries) {
    }

    public record OpenInvoice(UUID invoiceId, String number, String vendorInvoiceNo, UUID locationId, LocalDate invoiceDate, LocalDate dueDate,
                              BigDecimal total, BigDecimal settled, BigDecimal outstanding, long daysOverdue) {
    }

    public record Bucket(String label, BigDecimal amount) {
    }

    public record AgeingRow(UUID vendorId, String vendorCode, String vendorName, BigDecimal notDue, List<Bucket> overdue,
                            BigDecimal onAccount, BigDecimal net) {
    }

    public record Ageing(LocalDate asOf, List<String> buckets, List<AgeingRow> vendors, BigDecimal totalOutstanding, BigDecimal totalOnAccount) {
    }

    public record RegisterRow(String documentType, UUID id, String number, String vendorDocumentNo, UUID vendorId, String vendorCode,
                              String vendorName, UUID locationId, LocalDate documentDate, BigDecimal taxableAmount, BigDecimal taxAmount,
                              BigDecimal otherCharges, BigDecimal total) {
    }

    private final JdbcClient jdbc;
    private final FinanceReadModels readModels;
    private final FinanceProperties properties;

    public PayablesQueries(DataSource dataSource, FinanceReadModels readModels, FinanceProperties properties) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.properties = properties;
    }

    public PageResult<Balance> balances(String query, boolean outstandingOnly, LocalDate today, List<UUID> scope, int page, int size) {
        if (scope != null && scope.isEmpty()) {
            return PageResult.of(List.of(), page, size, 0);
        }
        String inScope = scope == null ? "" : " AND e.location_id IN (:scope)";
        String invScope = scope == null ? "" : " AND i.location_id IN (:scope)";
        Map<String, Object> params = new HashMap<>();
        params.put("today", Sql.date(today));
        if (scope != null) {
            params.put("scope", Sql.ids(scope));
        }
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (query != null && !query.isBlank()) {
            where.append(" AND (v.code LIKE :q OR v.name LIKE :q)");
            params.put("q", Sql.contains(query.strip()));
        }
        String from = """
                FROM rm_vendor v
                LEFT JOIN (SELECT e.vendor_id, SUM(e.credit) AS credit, SUM(e.debit) AS debit FROM vendor_ledger_entry e WHERE 1 = 1 %s
                    GROUP BY e.vendor_id) b ON b.vendor_id = v.id
                LEFT JOIN (SELECT i.vendor_id, SUM(i.total - i.settled_amount) AS overdue FROM payable_invoice i
                    WHERE i.due_date < :today AND i.settled_amount < i.total %s GROUP BY i.vendor_id) o ON o.vendor_id = v.id
                """.formatted(inScope, invScope);
        if (outstandingOnly) {
            where.append(" AND COALESCE(b.credit, 0) - COALESCE(b.debit, 0) <> 0");
        }
        long total = jdbc.sql("SELECT COUNT(*) " + from + where).params(params).query(Long.class).single();
        List<Balance> items = jdbc.sql("""
                SELECT v.id, v.code, v.name, COALESCE(b.credit, 0) AS credit, COALESCE(b.debit, 0) AS debit, COALESCE(o.overdue, 0) AS overdue
                """ + from + where + " ORDER BY v.code LIMIT :limit OFFSET :offset").params(params).param("limit", size)
                .param("offset", (long) page * size)
                .query((rs, n) -> new Balance(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getBigDecimal("credit"),
                        rs.getBigDecimal("debit"), rs.getBigDecimal("credit").subtract(rs.getBigDecimal("debit")), rs.getBigDecimal("overdue")))
                .list();
        return PageResult.of(items, page, size, total);
    }

    public Ledger ledger(UUID vendorId, LocalDate from, LocalDate to, List<UUID> scope) {
        Vendor vendor = readModels.vendor(vendorId);
        if (scope != null && scope.isEmpty()) {
            return new Ledger(vendor.id(), vendor.code(), vendor.name(), from, to, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, List.of());
        }
        String inScope = scope == null ? "" : " AND location_id IN (:scope)";
        Map<String, Object> params = new HashMap<>();
        params.put("vendor", Sql.id(vendorId));
        params.put("from", Sql.date(from));
        params.put("to", Sql.date(to));
        if (scope != null) {
            params.put("scope", Sql.ids(scope));
        }
        BigDecimal opening = jdbc.sql("SELECT COALESCE(SUM(credit - debit), 0) FROM vendor_ledger_entry WHERE vendor_id = :vendor AND entry_date < :from"
                + inScope).params(params).query(BigDecimal.class).single();
        BigDecimal[] running = {opening};
        BigDecimal[] totals = {BigDecimal.ZERO, BigDecimal.ZERO};
        List<LedgerRow> rows = jdbc.sql("""
                SELECT entry_date, entry_type, document_number, reference, due_date, debit, credit FROM vendor_ledger_entry
                WHERE vendor_id = :vendor AND entry_date BETWEEN :from AND :to""" + inScope + " ORDER BY entry_date, id")
                .params(params).query((rs, n) -> {
                    BigDecimal debit = rs.getBigDecimal("debit");
                    BigDecimal credit = rs.getBigDecimal("credit");
                    running[0] = running[0].add(credit).subtract(debit);
                    totals[0] = totals[0].add(debit);
                    totals[1] = totals[1].add(credit);
                    return new LedgerRow(Sql.date(rs, "entry_date"), rs.getString("entry_type"), rs.getString("document_number"),
                            rs.getString("reference"), Sql.date(rs, "due_date"), debit, credit, running[0]);
                }).list();
        return new Ledger(vendor.id(), vendor.code(), vendor.name(), from, to, opening, totals[0], totals[1], running[0], rows);
    }

    public List<OpenInvoice> openInvoices(UUID vendorId, LocalDate today, List<UUID> scope) {
        readModels.vendor(vendorId);
        if (scope != null && scope.isEmpty()) {
            return List.of();
        }
        String inScope = scope == null ? "" : " AND location_id IN (:scope)";
        var spec = jdbc.sql("""
                SELECT id, number, vendor_invoice_no, location_id, invoice_date, due_date, total, settled_amount FROM payable_invoice
                WHERE vendor_id = :vendor AND settled_amount < total""" + inScope + " ORDER BY due_date, invoice_date, id")
                .param("vendor", Sql.id(vendorId));
        if (scope != null) {
            spec = spec.param("scope", Sql.ids(scope));
        }
        return spec.query((rs, n) -> {
            LocalDate due = Sql.date(rs, "due_date");
            BigDecimal total = rs.getBigDecimal("total");
            BigDecimal settled = rs.getBigDecimal("settled_amount");
            return new OpenInvoice(Sql.uuid(rs, "id"), rs.getString("number"), rs.getString("vendor_invoice_no"), Sql.uuid(rs, "location_id"),
                    Sql.date(rs, "invoice_date"), due, total, settled, total.subtract(settled), Math.max(0, ChronoUnit.DAYS.between(due, today)));
        }).list();
    }

    /** Outstanding invoices by days past due, with on-account credits shown apart. Settlement state is the current one. */
    public Ageing ageing(LocalDate asOf, UUID vendorId, List<UUID> scope) {
        List<Integer> bounds = properties.ageingDays();
        List<String> labels = new ArrayList<>();
        int lower = 1;
        for (int bound : bounds) {
            labels.add(lower + "-" + bound);
            lower = bound + 1;
        }
        labels.add(">" + bounds.getLast());
        if (scope != null && scope.isEmpty()) {
            return new Ageing(asOf, labels, List.of(), BigDecimal.ZERO, BigDecimal.ZERO);
        }
        Map<String, Object> params = new HashMap<>();
        StringBuilder filter = new StringBuilder();
        if (vendorId != null) {
            filter.append(" AND x.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (scope != null) {
            filter.append(" AND x.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        params.put("asOf", Sql.date(asOf));
        record Open(UUID vendor, String code, String name, LocalDate due, BigDecimal amount) {
        }
        List<Open> open = jdbc.sql("""
                SELECT x.vendor_id, v.code, v.name, x.due_date, x.total - x.settled_amount AS amount FROM payable_invoice x
                JOIN rm_vendor v ON v.id = x.vendor_id WHERE x.settled_amount < x.total AND x.invoice_date <= :asOf""" + filter)
                .params(params).query((rs, n) -> new Open(Sql.uuid(rs, "vendor_id"), rs.getString("code"), rs.getString("name"),
                        Sql.date(rs, "due_date"), rs.getBigDecimal("amount"))).list();
        record Credit(UUID vendor, String code, String name, BigDecimal amount) {
        }
        List<Credit> credits = jdbc.sql("""
                SELECT x.vendor_id, v.code, v.name, SUM(x.amount) AS amount FROM (
                    SELECT vendor_id, location_id, unallocated_amount AS amount FROM payable_debit_note WHERE unallocated_amount > 0
                    UNION ALL
                    SELECT vendor_id, location_id, unallocated_amount FROM vendor_payment WHERE status = 'POSTED' AND unallocated_amount > 0
                ) x JOIN rm_vendor v ON v.id = x.vendor_id WHERE 1 = 1""" + filter + " GROUP BY x.vendor_id, v.code, v.name")
                .params(params).query((rs, n) -> new Credit(Sql.uuid(rs, "vendor_id"), rs.getString("code"), rs.getString("name"),
                        rs.getBigDecimal("amount"))).list();
        record Acc(String code, String name, BigDecimal[] buckets, BigDecimal[] notDueAndCredit) {
        }
        Map<UUID, Acc> byVendor = new LinkedHashMap<>();
        for (Open o : open) {
            Acc acc = byVendor.computeIfAbsent(o.vendor(), k -> new Acc(o.code(), o.name(), zeros(labels.size()), zeros(2)));
            long days = ChronoUnit.DAYS.between(o.due(), asOf);
            if (days <= 0) {
                acc.notDueAndCredit()[0] = acc.notDueAndCredit()[0].add(o.amount());
            } else {
                int bucket = bounds.size();
                for (int i = 0; i < bounds.size(); i++) {
                    if (days <= bounds.get(i)) {
                        bucket = i;
                        break;
                    }
                }
                acc.buckets()[bucket] = acc.buckets()[bucket].add(o.amount());
            }
        }
        for (Credit c : credits) {
            Acc acc = byVendor.computeIfAbsent(c.vendor(), k -> new Acc(c.code(), c.name(), zeros(labels.size()), zeros(2)));
            acc.notDueAndCredit()[1] = acc.notDueAndCredit()[1].add(c.amount());
        }
        List<AgeingRow> rows = new ArrayList<>();
        BigDecimal totalOutstanding = BigDecimal.ZERO;
        BigDecimal totalCredit = BigDecimal.ZERO;
        for (Map.Entry<UUID, Acc> e : byVendor.entrySet()) {
            Acc acc = e.getValue();
            List<Bucket> buckets = new ArrayList<>();
            BigDecimal outstanding = acc.notDueAndCredit()[0];
            for (int i = 0; i < labels.size(); i++) {
                buckets.add(new Bucket(labels.get(i), acc.buckets()[i]));
                outstanding = outstanding.add(acc.buckets()[i]);
            }
            totalOutstanding = totalOutstanding.add(outstanding);
            totalCredit = totalCredit.add(acc.notDueAndCredit()[1]);
            rows.add(new AgeingRow(e.getKey(), acc.code(), acc.name(), acc.notDueAndCredit()[0], buckets, acc.notDueAndCredit()[1],
                    outstanding.subtract(acc.notDueAndCredit()[1])));
        }
        rows.sort(java.util.Comparator.comparing(AgeingRow::vendorCode));
        return new Ageing(asOf, labels, rows, totalOutstanding, totalCredit);
    }

    /** Purchase register: posted invoices and debit notes in a date range. */
    public List<RegisterRow> purchaseRegister(LocalDate from, LocalDate to, UUID vendorId, List<UUID> scope) {
        if (scope != null && scope.isEmpty()) {
            return List.of();
        }
        Map<String, Object> params = new HashMap<>();
        params.put("from", Sql.date(from));
        params.put("to", Sql.date(to));
        StringBuilder filter = new StringBuilder();
        if (vendorId != null) {
            filter.append(" AND x.vendor_id = :vendor");
            params.put("vendor", Sql.id(vendorId));
        }
        if (scope != null) {
            filter.append(" AND x.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        return jdbc.sql("""
                SELECT x.*, v.code AS vendor_code, v.name AS vendor_name FROM (
                    SELECT 'INVOICE' AS doc_type, id, number, vendor_invoice_no AS vendor_doc, vendor_id, location_id, invoice_date AS doc_date,
                        taxable_amount, tax_amount, other_charges, total FROM payable_invoice WHERE invoice_date BETWEEN :from AND :to
                    UNION ALL
                    SELECT 'DEBIT_NOTE', id, number, reason_code, vendor_id, location_id, note_date, -amount, -tax_amount, 0, -total
                    FROM payable_debit_note WHERE note_date BETWEEN :from AND :to
                ) x LEFT JOIN rm_vendor v ON v.id = x.vendor_id WHERE 1 = 1""" + filter + " ORDER BY x.doc_date, x.number")
                .params(params).query((rs, n) -> new RegisterRow(rs.getString("doc_type"), Sql.uuid(rs, "id"), rs.getString("number"),
                        rs.getString("vendor_doc"), Sql.uuid(rs, "vendor_id"), rs.getString("vendor_code"), rs.getString("vendor_name"),
                        Sql.uuid(rs, "location_id"), Sql.date(rs, "doc_date"), rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("tax_amount"),
                        rs.getBigDecimal("other_charges"), rs.getBigDecimal("total"))).list();
    }

    private static BigDecimal[] zeros(int n) {
        BigDecimal[] values = new BigDecimal[n];
        java.util.Arrays.fill(values, BigDecimal.ZERO);
        return values;
    }
}
