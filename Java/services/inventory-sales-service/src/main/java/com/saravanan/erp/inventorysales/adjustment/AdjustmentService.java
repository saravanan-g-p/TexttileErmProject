package com.saravanan.erp.inventorysales.adjustment;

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
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock adjustments (Phase 3, Section 5.4): a user with {@code inventory.stock.adjust} requests one, and a
 * different user with {@code inventory.stock.adjust-approve} posts or rejects it. Nothing moves until it is
 * approved. Opening stock is an adjustment with reason OPENING_STOCK and a cost on every line.
 *
 * <p>A positive line of a tracked variant is one new roll, piece or lot, which gets its label on approval.
 * A negative line of a tracked variant names the unit it reduces.
 */
@Service
public class AdjustmentService {

    public static final String NOT_FOUND = "ADJUSTMENT_NOT_FOUND";
    public static final String NOT_PENDING = "ADJUSTMENT_NOT_PENDING";
    public static final String SELF_APPROVAL = "ADJUSTMENT_SELF_APPROVAL";
    public static final String COST_REQUIRED = "ADJUSTMENT_COST_REQUIRED";
    public static final String OPENING_MUST_ADD = "ADJUSTMENT_OPENING_MUST_ADD";
    public static final String UNIT_REQUIRED = "ADJUSTMENT_UNIT_REQUIRED";
    public static final String DOCUMENT_TYPE = "ADJ";
    public static final String SOURCE_TYPE = "ADJUSTMENT";
    public static final String EVENT_TYPE = "inventory.adjustment.posted";
    public static final Set<String> REASONS = Set.of("OPENING_STOCK", "COUNT_DIFFERENCE", "DAMAGE", "THEFT", "FOUND", "OTHER");

    public record LineRequest(UUID variantId, UUID stockUnitId, BigDecimal quantity, BigDecimal unitCost, String lotNumber) {
    }

    public record CreateRequest(UUID locationId, String reasonCode, String remarks, List<LineRequest> lines) {
    }

    public record Line(UUID id, int lineNo, UUID variantId, String sku, String productName, String stockUom, UUID stockUnitId,
                       String label, BigDecimal quantity, BigDecimal unitCost, String lotNumber) {
    }

    public record Adjustment(UUID id, String number, UUID locationId, String locationCode, String reasonCode, String remarks,
                             String status, UUID requestedBy, Instant requestedAt, UUID decidedBy, Instant decidedAt, int version,
                             List<Line> lines) {
    }

    public record AdjustmentPosted(UUID adjustmentId, String number, UUID locationId, String reasonCode, LocalDate businessDate,
                                   BigDecimal value) {
    }

    private final JdbcClient jdbc;
    private final ReadModels readModels;
    private final StockPosting posting;
    private final StockUnits units;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public AdjustmentService(DataSource dataSource, ReadModels readModels, StockPosting posting, StockUnits units,
                             DocumentNumbers numbers, AuditWriter audit, OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.posting = posting;
        this.units = units;
        this.numbers = numbers;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public Adjustment create(CreateRequest request, UUID actor) {
        Location location = readModels.stockLocation(request.locationId());
        boolean opening = "OPENING_STOCK".equals(request.reasonCode());
        int lineNo = 0;
        UUID id = UuidV7.generate();
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO stock_adjustment (id, location_id, reason_code, remarks, status, requested_by, requested_at,
                    created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :location, :reason, :remarks, 'PENDING', :actor, :now, :now, :actor, :now, :actor, 0)
                """).param("id", Sql.id(id)).param("location", Sql.id(location.id())).param("reason", request.reasonCode())
                .param("remarks", blankToNull(request.remarks())).param("actor", Sql.id(actor)).param("now", Sql.ts(now)).update();
        for (LineRequest line : request.lines()) {
            lineNo++;
            Variant variant = readModels.activeVariant(line.variantId());
            boolean adds = line.quantity().signum() > 0;
            if (opening && !adds) {
                throw ApiException.unprocessable(OPENING_MUST_ADD, "Line " + lineNo + ": opening stock adds stock only");
            }
            if (opening && line.unitCost() == null) {
                throw ApiException.unprocessable(COST_REQUIRED, "Line " + lineNo + ": opening stock needs the unit cost");
            }
            if (variant.tracked()) {
                if (adds && line.stockUnitId() != null) {
                    throw ApiException.unprocessable(StockPosting.STOCK_UNIT_NOT_ALLOWED,
                            "Line " + lineNo + ": added stock of " + variant.sku() + " becomes a new " + variant.trackingMode());
                }
                if (!adds && line.stockUnitId() == null) {
                    throw ApiException.unprocessable(UNIT_REQUIRED, "Line " + lineNo + ": name the " + variant.trackingMode()
                            + " of " + variant.sku() + " to reduce");
                }
                if (adds && line.unitCost() == null) {
                    throw ApiException.unprocessable(COST_REQUIRED, "Line " + lineNo + ": a new " + variant.trackingMode() + " needs its unit cost");
                }
            } else if (line.stockUnitId() != null) {
                throw ApiException.unprocessable(StockPosting.STOCK_UNIT_NOT_ALLOWED, "Line " + lineNo + ": " + variant.sku() + " is not tracked by unit");
            }
            jdbc.sql("""
                    INSERT INTO stock_adjustment_line (id, adjustment_id, line_no, variant_id, stock_unit_id, quantity, unit_cost, lot_number)
                    VALUES (:id, :adj, :no, :variant, :unit, :qty, :cost, :lot)
                    """).param("id", Sql.id(UuidV7.generate())).param("adj", Sql.id(id)).param("no", lineNo)
                    .param("variant", Sql.id(variant.id())).param("unit", Sql.id(line.stockUnitId())).param("qty", line.quantity())
                    .param("cost", line.unitCost()).param("lot", blankToNull(line.lotNumber())).update();
        }
        Adjustment created = get(id);
        audit.record(new AuditEntry("stock_adjustment", id, "CREATE", request.reasonCode(), blankToNull(request.remarks()), actor,
                location.id(), Map.of("lines", created.lines().size(), "status", "PENDING"), CorrelationId.current()));
        return created;
    }

    /** Posts a pending adjustment. The approver may not be the requester. */
    @Transactional
    public Adjustment approve(UUID id, String ifMatch, UUID actor) {
        Adjustment adjustment = lockPending(id, ifMatch);
        if (adjustment.requestedBy().equals(actor)) {
            throw ApiException.unprocessable(SELF_APPROVAL, "Another user must approve your adjustment");
        }
        Location location = readModels.location(adjustment.locationId());
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        String number = numbers.next(DOCUMENT_TYPE, location.siteId(), location.code(), today);
        boolean opening = "OPENING_STOCK".equals(adjustment.reasonCode());
        List<Movement> movements = new ArrayList<>();
        for (Line line : adjustment.lines()) {
            Variant variant = readModels.variant(line.variantId());
            boolean adds = line.quantity().signum() > 0;
            MovementType type = opening ? MovementType.OPENING : adds ? MovementType.ADJUSTMENT_IN : MovementType.ADJUSTMENT_OUT;
            UUID unitId = line.stockUnitId();
            if (variant.tracked() && adds) {
                unitId = units.create(variant, null, line.lotNumber(), line.quantity(), line.unitCost(), SOURCE_TYPE, id).id();
                jdbc.sql("UPDATE stock_adjustment_line SET stock_unit_id = :unit WHERE id = :id")
                        .param("unit", Sql.id(unitId)).param("id", Sql.id(line.id())).update();
            }
            movements.add(new Movement(type, location.id(), variant.id(), unitId, line.quantity().abs(), adds ? line.unitCost() : null));
        }
        var rows = posting.post(new Posting(SOURCE_TYPE, id, number, today, adjustment.reasonCode(), actor, movements));
        decide(adjustment, "POSTED", number, actor, now);
        BigDecimal value = rows.stream().map(r -> r.value()).reduce(BigDecimal.ZERO, BigDecimal::add);
        String correlationId = CorrelationId.current();
        audit.record(new AuditEntry("stock_adjustment", id, "APPROVE", adjustment.reasonCode(), null, actor, location.id(),
                Map.of("number", number, "value", value), correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "stock_adjustment", id, location.siteId().toString(),
                new AdjustmentPosted(id, number, location.id(), adjustment.reasonCode(), today, value)), correlationId);
        return get(id);
    }

    @Transactional
    public Adjustment reject(UUID id, String ifMatch, String remarks, UUID actor) {
        Adjustment adjustment = lockPending(id, ifMatch);
        decide(adjustment, "REJECTED", null, actor, clock.instant());
        audit.record(new AuditEntry("stock_adjustment", id, "REJECT", adjustment.reasonCode(), blankToNull(remarks), actor,
                adjustment.locationId(), Map.of("status", "REJECTED"), CorrelationId.current()));
        return get(id);
    }

    private Adjustment lockPending(UUID id, String ifMatch) {
        int version = jdbc.sql("SELECT version FROM stock_adjustment WHERE id = :id FOR UPDATE").param("id", Sql.id(id))
                .query(Integer.class).optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No adjustment " + id));
        EntityTags.check(ifMatch, version);
        Adjustment adjustment = get(id);
        if (!"PENDING".equals(adjustment.status())) {
            throw ApiException.conflict(NOT_PENDING, "The adjustment is already " + adjustment.status());
        }
        return adjustment;
    }

    private void decide(Adjustment adjustment, String status, String number, UUID actor, Instant now) {
        jdbc.sql("""
                UPDATE stock_adjustment SET status = :status, number = :number, decided_by = :actor, decided_at = :now,
                    updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("status", status).param("number", number).param("actor", Sql.id(actor)).param("now", Sql.ts(now))
                .param("id", Sql.id(adjustment.id())).update();
    }

    @Transactional(readOnly = true)
    public Adjustment get(UUID id) {
        Adjustment header = jdbc.sql("SELECT a.*, l.code AS location_code FROM stock_adjustment a JOIN rm_location l ON l.id = a.location_id WHERE a.id = :id")
                .param("id", Sql.id(id)).query(AdjustmentService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No adjustment " + id));
        List<Line> lines = jdbc.sql("""
                SELECT a.*, v.sku, v.product_name, v.stock_uom, u.label_code FROM stock_adjustment_line a
                JOIN rm_variant v ON v.id = a.variant_id LEFT JOIN stock_unit u ON u.id = a.stock_unit_id
                WHERE a.adjustment_id = :id ORDER BY a.line_no
                """).param("id", Sql.id(id))
                .query((rs, n) -> new Line(Sql.uuid(rs, "id"), rs.getInt("line_no"), Sql.uuid(rs, "variant_id"), rs.getString("sku"),
                        rs.getString("product_name"), rs.getString("stock_uom"), Sql.uuid(rs, "stock_unit_id"), rs.getString("label_code"),
                        rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_cost"), rs.getString("lot_number")))
                .list();
        return new Adjustment(header.id(), header.number(), header.locationId(), header.locationCode(), header.reasonCode(),
                header.remarks(), header.status(), header.requestedBy(), header.requestedAt(), header.decidedBy(), header.decidedAt(),
                header.version(), lines);
    }

    private static Adjustment header(ResultSet rs, int n) throws SQLException {
        return new Adjustment(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "location_id"), rs.getString("location_code"),
                rs.getString("reason_code"), rs.getString("remarks"), rs.getString("status"), Sql.uuid(rs, "requested_by"),
                Sql.instant(rs, "requested_at"), Sql.uuid(rs, "decided_by"), Sql.instant(rs, "decided_at"), rs.getInt("version"), List.of());
    }

    @Transactional(readOnly = true)
    public PageResult<Adjustment> list(UUID locationId, String status, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder("1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            where.append(" AND a.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND a.status = :status");
            params.put("status", status);
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND l.site_location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        String from = " FROM stock_adjustment a JOIN rm_location l ON l.id = a.location_id WHERE " + where;
        long total = jdbc.sql("SELECT COUNT(*)" + from).params(params).query(Long.class).single();
        List<Adjustment> rows = jdbc.sql("SELECT a.*, l.code AS location_code" + from + " ORDER BY a.requested_at DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long) page * size).query(AdjustmentService::header).list();
        return PageResult.of(rows, page, size, total);
    }

    /** The site a location belongs to, for the location access check. */
    public UUID siteOf(UUID locationId) {
        return readModels.location(locationId).siteId();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
