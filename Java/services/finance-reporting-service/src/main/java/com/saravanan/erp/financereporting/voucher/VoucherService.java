package com.saravanan.erp.financereporting.voucher;

import com.saravanan.erp.financereporting.readmodel.FinanceReadModels;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.numbering.DocumentNumbers;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.PageResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Voucher listing and export batches (Phase 3, Section 6.10). An export takes every voucher in the date range
 * that has not been exported, locks it to a new numbered batch and produces a neutral CSV. A batch can be
 * downloaded again at any time; a voucher is never exported twice. <b>[PENDING-P4]</b> The file layout is
 * generic until the accounting package is chosen; an importer for that package maps these columns.
 */
@Service
public class VoucherService {

    public static final String NOTHING_TO_EXPORT = "VOUCHER_NOTHING_TO_EXPORT";
    public static final String BATCH_NOT_FOUND = "VOUCHER_BATCH_NOT_FOUND";
    public static final String RANGE_INVALID = "VOUCHER_RANGE_INVALID";

    public record VoucherLine(int lineNo, String ledgerCode, String partyCode, BigDecimal debit, BigDecimal credit) {
    }

    public record Voucher(UUID id, String voucherType, LocalDate voucherDate, UUID locationId, String locationCode, String sourceNumber,
                          String partyCode, String narration, BigDecimal amount, UUID exportBatchId, List<VoucherLine> lines) {
    }

    public record Batch(UUID id, String number, LocalDate fromDate, LocalDate toDate, UUID locationId, int voucherCount, BigDecimal totalAmount,
                        Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final FinanceReadModels readModels;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final Clock clock;

    public VoucherService(DataSource dataSource, FinanceReadModels readModels, DocumentNumbers numbers, AuditWriter audit, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
    }

    public PageResult<Voucher> list(LocalDate from, LocalDate to, String type, UUID locationId, Boolean exported, List<UUID> scope, int page,
                                    int size) {
        if (scope != null && scope.isEmpty()) {
            return PageResult.of(List.of(), page, size, 0);
        }
        StringBuilder where = new StringBuilder(" WHERE v.voucher_date BETWEEN :from AND :to");
        Map<String, Object> params = new HashMap<>();
        params.put("from", Sql.date(from));
        params.put("to", Sql.date(to));
        if (type != null && !type.isBlank()) {
            where.append(" AND v.voucher_type = :type");
            params.put("type", type);
        }
        if (locationId != null) {
            where.append(" AND v.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (exported != null) {
            where.append(exported ? " AND v.export_batch_id IS NOT NULL" : " AND v.export_batch_id IS NULL");
        }
        if (scope != null) {
            where.append(" AND v.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM voucher v" + where).params(params).query(Long.class).single();
        List<UUID> ids = jdbc.sql("SELECT v.id FROM voucher v" + where + " ORDER BY v.voucher_date, v.id LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long) page * size).query((rs, n) -> Sql.uuid(rs, "id")).list();
        return PageResult.of(load(ids), page, size, total);
    }

    @Transactional
    public Batch export(LocalDate from, LocalDate to, UUID locationId, UUID actor) {
        if (to.isBefore(from) || from.plusDays(366).isBefore(to)) {
            throw ApiException.unprocessable(RANGE_INVALID, "Export a range of up to one year, from before to");
        }
        Map<String, Object> params = new HashMap<>();
        params.put("from", Sql.date(from));
        params.put("to", Sql.date(to));
        String filter = "";
        if (locationId != null) {
            filter = " AND location_id = :location";
            params.put("location", Sql.id(locationId));
        }
        record Row(UUID id, BigDecimal amount) {
        }
        List<Row> rows = jdbc.sql("SELECT id, amount FROM voucher WHERE export_batch_id IS NULL AND voucher_date BETWEEN :from AND :to" + filter
                + " ORDER BY id FOR UPDATE").params(params).query((rs, n) -> new Row(Sql.uuid(rs, "id"), rs.getBigDecimal("amount"))).list();
        if (rows.isEmpty()) {
            throw ApiException.unprocessable(NOTHING_TO_EXPORT, "No vouchers left to export between " + from + " and " + to);
        }
        UUID id = UuidV7.generate();
        String locationCode = locationId == null ? "ALL" : readModels.location(locationId).code();
        String number = numbers.next("EXP", locationId, locationCode, to);
        BigDecimal total = rows.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO voucher_export_batch (id, number, from_date, to_date, location_id, voucher_count, total_amount, created_at, created_by)
                VALUES (:id, :number, :from, :to, :location, :count, :total, :now, :actor)
                """).param("id", Sql.id(id)).param("number", number).param("from", Sql.date(from)).param("to", Sql.date(to))
                .param("location", Sql.id(locationId)).param("count", rows.size()).param("total", total).param("now", Sql.ts(now))
                .param("actor", Sql.id(actor)).update();
        jdbc.sql("UPDATE voucher SET export_batch_id = :batch WHERE id IN (:ids)").param("batch", Sql.id(id))
                .param("ids", Sql.ids(rows.stream().map(Row::id).toList())).update();
        audit.record(new AuditEntry("voucher_export_batch", id, "EXPORT", null, null, actor, locationId,
                Map.of("number", number, "vouchers", rows.size(), "total", total), CorrelationId.current()));
        return batch(id);
    }

    public Batch batch(UUID id) {
        return jdbc.sql("SELECT * FROM voucher_export_batch WHERE id = :id").param("id", Sql.id(id)).query((rs, n) -> new Batch(Sql.uuid(rs, "id"),
                rs.getString("number"), Sql.date(rs, "from_date"), Sql.date(rs, "to_date"), Sql.uuid(rs, "location_id"), rs.getInt("voucher_count"),
                rs.getBigDecimal("total_amount"), Sql.instant(rs, "created_at"))).optional()
                .orElseThrow(() -> ApiException.notFound(BATCH_NOT_FOUND, "No export batch " + id));
    }

    public PageResult<Batch> batches(int page, int size) {
        long total = jdbc.sql("SELECT COUNT(*) FROM voucher_export_batch").query(Long.class).single();
        List<Batch> items = jdbc.sql("SELECT id FROM voucher_export_batch ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("limit", size).param("offset", (long) page * size).query((rs, n) -> Sql.uuid(rs, "id")).list().stream().map(this::batch)
                .toList();
        return PageResult.of(items, page, size, total);
    }

    /** The batch as CSV (RFC 4180), one row per voucher line. */
    public String csv(UUID batchId) {
        Batch batch = batch(batchId);
        List<UUID> ids = jdbc.sql("SELECT id FROM voucher WHERE export_batch_id = :batch ORDER BY voucher_date, id").param("batch", Sql.id(batchId))
                .query((rs, n) -> Sql.uuid(rs, "id")).list();
        StringBuilder out = new StringBuilder("batch,voucher_type,voucher_date,document_number,location,line_no,ledger,party,debit,credit,narration\r\n");
        for (Voucher v : load(ids)) {
            for (VoucherLine l : v.lines()) {
                out.append(String.join(",", cell(batch.number()), cell(v.voucherType()), cell(v.voucherDate().toString()), cell(v.sourceNumber()),
                        cell(v.locationCode()), Integer.toString(l.lineNo()), cell(l.ledgerCode()), cell(l.partyCode()),
                        l.debit().toPlainString(), l.credit().toPlainString(), cell(v.narration()))).append("\r\n");
            }
        }
        return out.toString();
    }

    private List<Voucher> load(List<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<VoucherLine>> lines = new HashMap<>();
        jdbc.sql("SELECT voucher_id, line_no, ledger_code, party_code, debit, credit FROM voucher_line WHERE voucher_id IN (:ids) ORDER BY line_no")
                .param("ids", Sql.ids(ids)).query((rs, n) -> {
                    lines.computeIfAbsent(Sql.uuid(rs, "voucher_id"), k -> new ArrayList<>()).add(new VoucherLine(rs.getInt("line_no"),
                            rs.getString("ledger_code"), rs.getString("party_code"), rs.getBigDecimal("debit"), rs.getBigDecimal("credit")));
                    return null;
                }).list();
        Map<UUID, Voucher> byId = new LinkedHashMap<>();
        jdbc.sql("SELECT v.*, l.code AS location_code FROM voucher v LEFT JOIN rm_location l ON l.id = v.location_id WHERE v.id IN (:ids)")
                .param("ids", Sql.ids(ids)).query((rs, n) -> {
                    UUID id = Sql.uuid(rs, "id");
                    String code = rs.getString("location_code");
                    byId.put(id, new Voucher(id, rs.getString("voucher_type"), Sql.date(rs, "voucher_date"), Sql.uuid(rs, "location_id"),
                            code != null ? code : Sql.uuid(rs, "location_id").toString(), rs.getString("source_number"), rs.getString("party_code"),
                            rs.getString("narration"), rs.getBigDecimal("amount"), Sql.uuid(rs, "export_batch_id"),
                            List.copyOf(lines.getOrDefault(id, List.of()))));
                    return null;
                }).list();
        return ids.stream().map(byId::get).toList();
    }

    private static String cell(String value) {
        if (value == null) {
            return "";
        }
        String safe = value;
        // A leading =, +, - or @ would run as a formula when the file is opened in a spreadsheet.
        if (!safe.isEmpty() && "=+-@".indexOf(safe.charAt(0)) >= 0) {
            safe = "'" + safe;
        }
        if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }
}
