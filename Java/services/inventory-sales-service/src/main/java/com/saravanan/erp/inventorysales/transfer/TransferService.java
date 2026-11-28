package com.saravanan.erp.inventorysales.transfer;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Location;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Variant;
import com.saravanan.erp.inventorysales.stock.Movement;
import com.saravanan.erp.inventorysales.stock.MovementType;
import com.saravanan.erp.inventorysales.stock.Posting;
import com.saravanan.erp.inventorysales.stock.StockPosting;
import com.saravanan.erp.inventorysales.stock.StockUnits;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.numbering.DocumentNumbers;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import java.math.BigDecimal;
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
 * Stock transfers between sites (Phase 3, Section 5.3).
 * <ol>
 *   <li>Request: what the destination needs.</li>
 *   <li>Dispatch at the source: stock moves from the source site into the destination's IN_TRANSIT location. A
 *       roll sent in part is first cut into a child roll with its own label (UNIT_SPLIT_OUT and UNIT_SPLIT_IN).</li>
 *   <li>Receive at the destination: what arrived moves into the destination site; the rest is posted as
 *       TRANSIT_SHORTAGE.</li>
 * </ol>
 */
@Service
public class TransferService {

    public static final String NOT_FOUND = "TRANSFER_NOT_FOUND";
    public static final String WRONG_STATUS = "TRANSFER_WRONG_STATUS";
    public static final String SAME_SITE = "TRANSFER_SAME_SITE";
    public static final String NOT_A_SITE = "TRANSFER_NOT_A_SITE";
    public static final String BAD_DISPATCH = "TRANSFER_DISPATCH_INVALID";
    public static final String BAD_RECEIPT = "TRANSFER_RECEIPT_INVALID";
    public static final String DOCUMENT_TYPE = "TRF";
    public static final String SOURCE_TYPE = "TRANSFER";

    public record LineRequest(UUID variantId, BigDecimal quantity) {
    }

    public record UnitDispatch(UUID stockUnitId, BigDecimal quantity) {
    }

    public record LineDispatch(UUID lineId, BigDecimal quantity, List<UnitDispatch> units) {
    }

    public record UnitReceipt(UUID stockUnitId, BigDecimal receivedQuantity) {
    }

    public record LineReceipt(UUID lineId, BigDecimal receivedQuantity, List<UnitReceipt> units) {
    }

    public record TransferUnit(UUID stockUnitId, String label, UUID cutFromUnitId, BigDecimal quantity, BigDecimal receivedQuantity) {
    }

    public record Line(UUID id, int lineNo, UUID variantId, String sku, String productName, String stockUom, String trackingMode,
                       BigDecimal requestedQuantity, BigDecimal dispatchedQuantity, BigDecimal receivedQuantity, BigDecimal shortageQuantity,
                       List<TransferUnit> units) {
    }

    public record Transfer(UUID id, String number, UUID fromLocationId, String fromCode, UUID toLocationId, String toCode, String status,
                           String remarks, Instant requestedAt, Instant dispatchedAt, Instant receivedAt, int version, List<Line> lines) {
    }

    private final JdbcClient jdbc;
    private final ReadModels readModels;
    private final StockPosting posting;
    private final StockUnits units;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final Clock clock;

    public TransferService(DataSource dataSource, ReadModels readModels, StockPosting posting, StockUnits units, DocumentNumbers numbers,
                           AuditWriter audit, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.posting = posting;
        this.units = units;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Transfer request(UUID fromId, UUID toId, String remarks, List<LineRequest> lines, UUID actor) {
        Location from = site(fromId);
        Location to = site(toId);
        if (from.id().equals(to.id())) {
            throw ApiException.unprocessable(SAME_SITE, "Choose two different sites");
        }
        readModels.subLocation(to.id(), "IN_TRANSIT");
        Instant now = clock.instant();
        UUID id = UuidV7.generate();
        String number = numbers.next(DOCUMENT_TYPE, from.id(), from.code(), BusinessCalendar.businessDate(now));
        jdbc.sql("""
                INSERT INTO stock_transfer (id, number, from_location_id, to_location_id, status, remarks, requested_by, requested_at,
                    updated_at, updated_by, version)
                VALUES (:id, :number, :from, :to, 'REQUESTED', :remarks, :actor, :now, :now, :actor, 0)
                """).param("id", Sql.id(id)).param("number", number).param("from", Sql.id(from.id())).param("to", Sql.id(to.id()))
                .param("remarks", remarks == null || remarks.isBlank() ? null : remarks.strip()).param("actor", Sql.id(actor))
                .param("now", Sql.ts(now)).update();
        Set<UUID> seen = new HashSet<>();
        int lineNo = 0;
        for (LineRequest line : lines) {
            Variant variant = readModels.activeVariant(line.variantId());
            if (!seen.add(variant.id())) {
                throw ApiException.unprocessable(BAD_DISPATCH, variant.sku() + " is on two lines");
            }
            jdbc.sql("""
                    INSERT INTO stock_transfer_line (id, transfer_id, line_no, variant_id, requested_quantity, dispatched_quantity,
                        received_quantity, shortage_quantity)
                    VALUES (:id, :t, :no, :variant, :qty, 0, 0, 0)
                    """).param("id", Sql.id(UuidV7.generate())).param("t", Sql.id(id)).param("no", ++lineNo)
                    .param("variant", Sql.id(variant.id())).param("qty", line.quantity()).update();
        }
        audit.record(AuditEntry.of("stock_transfer", id, "REQUEST", actor, Map.of("number", number, "lines", lines.size()), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Transfer dispatch(UUID id, String ifMatch, List<LineDispatch> dispatches, UUID actor) {
        Transfer transfer = lock(id, ifMatch, "REQUESTED");
        UUID transit = readModels.subLocation(transfer.toLocationId(), "IN_TRANSIT").id();
        Map<UUID, Line> lines = byId(transfer);
        List<Movement> splits = new ArrayList<>();
        List<Movement> moves = new ArrayList<>();
        Set<UUID> dispatchedLines = new HashSet<>();
        for (LineDispatch d : dispatches) {
            Line line = lines.get(d.lineId());
            if (line == null || !dispatchedLines.add(d.lineId())) {
                throw ApiException.unprocessable(BAD_DISPATCH, "Line " + d.lineId() + " is not on this transfer or appears twice");
            }
            Variant variant = readModels.variant(line.variantId());
            BigDecimal total = BigDecimal.ZERO;
            if (variant.tracked()) {
                List<UnitDispatch> sent = d.units() == null ? List.of() : d.units();
                if (sent.isEmpty()) {
                    throw ApiException.unprocessable(BAD_DISPATCH, "Line " + line.lineNo() + ": scan the rolls or pieces you send");
                }
                Set<UUID> seen = new HashSet<>();
                for (UnitDispatch unit : sent) {
                    if (!seen.add(unit.stockUnitId())) {
                        throw ApiException.unprocessable(BAD_DISPATCH, "A unit is scanned twice on line " + line.lineNo());
                    }
                    var stockUnit = units.find(unit.stockUnitId())
                            .filter(u -> u.variantId().equals(variant.id()))
                            .orElseThrow(() -> ApiException.unprocessable(BAD_DISPATCH, "Unit " + unit.stockUnitId() + " is not " + variant.sku()));
                    BigDecimal onHand = posting.balance(transfer.fromLocationId(), variant.id(), stockUnit.id());
                    BigDecimal quantity = unit.quantity() == null ? onHand : unit.quantity();
                    if (quantity.signum() <= 0 || quantity.compareTo(onHand) > 0) {
                        throw ApiException.unprocessable(StockPosting.INSUFFICIENT_STOCK, "Unit " + stockUnit.label() + " has "
                                + onHand.stripTrailingZeros().toPlainString() + " " + variant.stockUom() + " here");
                    }
                    UUID sentUnit = stockUnit.id();
                    UUID cutFrom = null;
                    if (quantity.compareTo(onHand) < 0) {
                        // Cut the length being sent into a child roll with its own label, at the parent's cost.
                        sentUnit = units.create(variant, stockUnit.id(), stockUnit.lotNumber(), quantity, stockUnit.unitCost(), SOURCE_TYPE, id).id();
                        cutFrom = stockUnit.id();
                        splits.add(Movement.of(MovementType.UNIT_SPLIT_OUT, transfer.fromLocationId(), variant.id(), stockUnit.id(), quantity));
                        splits.add(Movement.of(MovementType.UNIT_SPLIT_IN, transfer.fromLocationId(), variant.id(), sentUnit, quantity));
                    }
                    moves.add(Movement.of(MovementType.TRANSFER_OUT, transfer.fromLocationId(), variant.id(), sentUnit, quantity));
                    moves.add(Movement.of(MovementType.TRANSFER_IN, transit, variant.id(), sentUnit, quantity));
                    jdbc.sql("""
                            INSERT INTO stock_transfer_unit (id, transfer_line_id, stock_unit_id, cut_from_unit_id, quantity)
                            VALUES (:id, :line, :unit, :cut, :qty)
                            """).param("id", Sql.id(UuidV7.generate())).param("line", Sql.id(line.id())).param("unit", Sql.id(sentUnit))
                            .param("cut", Sql.id(cutFrom)).param("qty", quantity).update();
                    total = total.add(quantity);
                }
            } else {
                if (d.units() != null && !d.units().isEmpty()) {
                    throw ApiException.unprocessable(BAD_DISPATCH, variant.sku() + " is not tracked by unit");
                }
                total = d.quantity() == null ? BigDecimal.ZERO : d.quantity();
                if (total.signum() > 0) {
                    moves.add(Movement.of(MovementType.TRANSFER_OUT, transfer.fromLocationId(), variant.id(), null, total));
                    moves.add(Movement.of(MovementType.TRANSFER_IN, transit, variant.id(), null, total));
                }
            }
            jdbc.sql("UPDATE stock_transfer_line SET dispatched_quantity = :q WHERE id = :id").param("q", total)
                    .param("id", Sql.id(line.id())).update();
        }
        if (moves.isEmpty()) {
            throw ApiException.unprocessable(BAD_DISPATCH, "Nothing to dispatch");
        }
        LocalDate today = BusinessCalendar.businessDate(clock.instant());
        if (!splits.isEmpty()) {
            posting.post(new Posting(SOURCE_TYPE, id, transfer.number(), today, "ROLL_CUT", actor, splits));
        }
        posting.post(new Posting(SOURCE_TYPE, id, transfer.number(), today, null, actor, moves));
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE stock_transfer SET status = 'DISPATCHED', dispatched_by = :actor, dispatched_at = :now, updated_at = :now,
                    updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("stock_transfer", id, "DISPATCH", actor, Map.of("lines", dispatches.size()), CorrelationId.current()));
        return get(id);
    }

    /** Receives what arrived. Lines or units not named arrived in full. */
    @Transactional
    public Transfer receive(UUID id, String ifMatch, List<LineReceipt> receipts, UUID actor) {
        Transfer transfer = lock(id, ifMatch, "DISPATCHED");
        UUID transit = readModels.subLocation(transfer.toLocationId(), "IN_TRANSIT").id();
        Map<UUID, LineReceipt> byLine = new HashMap<>();
        for (LineReceipt receipt : receipts) {
            if (byId(transfer).get(receipt.lineId()) == null || byLine.put(receipt.lineId(), receipt) != null) {
                throw ApiException.unprocessable(BAD_RECEIPT, "Line " + receipt.lineId() + " is not on this transfer or appears twice");
            }
        }
        List<Movement> moves = new ArrayList<>();
        for (Line line : transfer.lines()) {
            if (line.dispatchedQuantity().signum() == 0) {
                continue;
            }
            LineReceipt receipt = byLine.get(line.id());
            BigDecimal received = BigDecimal.ZERO;
            if (!line.units().isEmpty()) {
                Map<UUID, BigDecimal> unitReceipts = new HashMap<>();
                if (receipt != null && receipt.units() != null) {
                    receipt.units().forEach(u -> unitReceipts.put(u.stockUnitId(), u.receivedQuantity()));
                }
                for (TransferUnit unit : line.units()) {
                    BigDecimal got = unitReceipts.getOrDefault(unit.stockUnitId(), unit.quantity());
                    unitReceipts.remove(unit.stockUnitId());
                    if (got == null || got.signum() < 0 || got.compareTo(unit.quantity()) > 0) {
                        throw ApiException.unprocessable(BAD_RECEIPT, "Unit " + unit.label() + ": received must be 0 to "
                                + unit.quantity().stripTrailingZeros().toPlainString());
                    }
                    move(moves, transit, transfer.toLocationId(), line.variantId(), unit.stockUnitId(), got, unit.quantity().subtract(got));
                    jdbc.sql("UPDATE stock_transfer_unit SET received_quantity = :q WHERE transfer_line_id = :line AND stock_unit_id = :unit")
                            .param("q", got).param("line", Sql.id(line.id())).param("unit", Sql.id(unit.stockUnitId())).update();
                    received = received.add(got);
                }
                if (!unitReceipts.isEmpty()) {
                    throw ApiException.unprocessable(BAD_RECEIPT, "Line " + line.lineNo() + " names a unit that was not sent");
                }
            } else {
                received = receipt == null || receipt.receivedQuantity() == null ? line.dispatchedQuantity() : receipt.receivedQuantity();
                if (received.signum() < 0 || received.compareTo(line.dispatchedQuantity()) > 0) {
                    throw ApiException.unprocessable(BAD_RECEIPT, "Line " + line.lineNo() + ": received must be 0 to "
                            + line.dispatchedQuantity().stripTrailingZeros().toPlainString());
                }
                move(moves, transit, transfer.toLocationId(), line.variantId(), null, received, line.dispatchedQuantity().subtract(received));
            }
            jdbc.sql("UPDATE stock_transfer_line SET received_quantity = :r, shortage_quantity = :s WHERE id = :id")
                    .param("r", received).param("s", line.dispatchedQuantity().subtract(received)).param("id", Sql.id(line.id())).update();
        }
        LocalDate today = BusinessCalendar.businessDate(clock.instant());
        if (!moves.isEmpty()) {
            posting.post(new Posting(SOURCE_TYPE, id, transfer.number(), today, null, actor, moves));
        }
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE stock_transfer SET status = 'RECEIVED', received_by = :actor, received_at = :now, updated_at = :now,
                    updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("stock_transfer", id, "RECEIVE", actor, Map.of("status", "RECEIVED"), CorrelationId.current()));
        return get(id);
    }

    private static void move(List<Movement> moves, UUID transit, UUID site, UUID variantId, UUID unitId, BigDecimal received,
                             BigDecimal shortage) {
        if (received.signum() > 0) {
            moves.add(Movement.of(MovementType.TRANSFER_OUT, transit, variantId, unitId, received));
            moves.add(Movement.of(MovementType.TRANSFER_IN, site, variantId, unitId, received));
        }
        if (shortage.signum() > 0) {
            moves.add(Movement.of(MovementType.TRANSIT_SHORTAGE, transit, variantId, unitId, shortage));
        }
    }

    @Transactional
    public Transfer cancel(UUID id, String ifMatch, UUID actor) {
        lock(id, ifMatch, "REQUESTED");
        jdbc.sql("UPDATE stock_transfer SET status = 'CANCELLED', updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id")
                .param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("stock_transfer", id, "CANCEL", actor, Map.of("status", "CANCELLED"), CorrelationId.current()));
        return get(id);
    }

    private Location site(UUID id) {
        Location location = readModels.stockLocation(id);
        if (!location.isSite()) {
            throw ApiException.unprocessable(NOT_A_SITE, location.code() + " is a sub-location: transfer between sites");
        }
        return location;
    }

    private static Map<UUID, Line> byId(Transfer transfer) {
        Map<UUID, Line> lines = new HashMap<>();
        transfer.lines().forEach(l -> lines.put(l.id(), l));
        return lines;
    }

    private Transfer lock(UUID id, String ifMatch, String status) {
        int version = jdbc.sql("SELECT version FROM stock_transfer WHERE id = :id FOR UPDATE").param("id", Sql.id(id)).query(Integer.class)
                .optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No transfer " + id));
        EntityTags.check(ifMatch, version);
        Transfer transfer = get(id);
        if (!status.equals(transfer.status())) {
            throw ApiException.conflict(WRONG_STATUS, "The transfer is " + transfer.status());
        }
        return transfer;
    }

    private static final String SELECT = """
            SELECT t.*, f.code AS from_code, d.code AS to_code FROM stock_transfer t JOIN rm_location f ON f.id = t.from_location_id
            JOIN rm_location d ON d.id = t.to_location_id
            """;

    private static Transfer header(ResultSet rs, int n) throws SQLException {
        return new Transfer(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "from_location_id"), rs.getString("from_code"),
                Sql.uuid(rs, "to_location_id"), rs.getString("to_code"), rs.getString("status"), rs.getString("remarks"),
                Sql.instant(rs, "requested_at"), Sql.instant(rs, "dispatched_at"), Sql.instant(rs, "received_at"), rs.getInt("version"), List.of());
    }

    @Transactional(readOnly = true)
    public Transfer get(UUID id) {
        Transfer h = jdbc.sql(SELECT + " WHERE t.id = :id").param("id", Sql.id(id)).query(TransferService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No transfer " + id));
        Map<UUID, List<TransferUnit>> unitsByLine = new HashMap<>();
        jdbc.sql("""
                SELECT tu.*, u.label_code FROM stock_transfer_unit tu JOIN stock_unit u ON u.id = tu.stock_unit_id
                JOIN stock_transfer_line l ON l.id = tu.transfer_line_id WHERE l.transfer_id = :id ORDER BY u.label_code
                """).param("id", Sql.id(id)).query((rs, n) -> {
                    unitsByLine.computeIfAbsent(Sql.uuid(rs, "transfer_line_id"), k -> new ArrayList<>()).add(new TransferUnit(
                            Sql.uuid(rs, "stock_unit_id"), rs.getString("label_code"), Sql.uuid(rs, "cut_from_unit_id"),
                            rs.getBigDecimal("quantity"), rs.getBigDecimal("received_quantity")));
                    return 0;
                }).list();
        List<Line> lines = jdbc.sql("""
                SELECT l.*, v.sku, v.product_name, v.stock_uom, v.tracking_mode FROM stock_transfer_line l JOIN rm_variant v ON v.id = l.variant_id
                WHERE l.transfer_id = :id ORDER BY l.line_no
                """).param("id", Sql.id(id)).query((rs, n) -> {
                    UUID lineId = Sql.uuid(rs, "id");
                    return new Line(lineId, rs.getInt("line_no"), Sql.uuid(rs, "variant_id"), rs.getString("sku"), rs.getString("product_name"),
                            rs.getString("stock_uom"), rs.getString("tracking_mode"), rs.getBigDecimal("requested_quantity"),
                            rs.getBigDecimal("dispatched_quantity"), rs.getBigDecimal("received_quantity"), rs.getBigDecimal("shortage_quantity"),
                            unitsByLine.getOrDefault(lineId, List.of()));
                }).list();
        return new Transfer(h.id(), h.number(), h.fromLocationId(), h.fromCode(), h.toLocationId(), h.toCode(), h.status(), h.remarks(),
                h.requestedAt(), h.dispatchedAt(), h.receivedAt(), h.version(), lines);
    }

    @Transactional(readOnly = true)
    public PageResult<Transfer> list(UUID locationId, String status, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            where.append(" AND (t.from_location_id = :location OR t.to_location_id = :location)");
            params.put("location", Sql.id(locationId));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND t.status IN (:status)");
            params.put("status", List.of(status.split(",")));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND (t.from_location_id IN (:scope) OR t.to_location_id IN (:scope))");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM stock_transfer t" + where).params(params).query(Long.class).single();
        List<Transfer> rows = jdbc.sql(SELECT + where + " ORDER BY t.requested_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(TransferService::header).list();
        return PageResult.of(rows, page, size, total);
    }
}
