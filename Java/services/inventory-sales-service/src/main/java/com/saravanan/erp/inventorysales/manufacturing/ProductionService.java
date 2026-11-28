package com.saravanan.erp.inventorysales.manufacturing;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Location;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Variant;
import com.saravanan.erp.inventorysales.stock.LedgerRow;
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
import java.math.RoundingMode;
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
 * Production orders (Phase 3, Section 8). DRAFT, RELEASED, IN_PROGRESS once materials are issued, then
 * COMPLETED. Issues post PRODUCTION_ISSUE at the order's location at stock cost; completion posts
 * PRODUCTION_RECEIPT of the output at material value plus piece rate times quantity ([PROVISIONAL] costing),
 * creating one labelled piece per unit for piece-tracked output, or one lot.
 */
@Service
public class ProductionService {

    public static final String NOT_FOUND = "PRODUCTION_ORDER_NOT_FOUND";
    public static final String WRONG_STATUS = "PRODUCTION_ORDER_WRONG_STATUS";
    public static final String BAD_ISSUE = "PRODUCTION_ISSUE_INVALID";
    public static final String NOTHING_ISSUED = "PRODUCTION_NOTHING_ISSUED";
    public static final String WHOLE_PIECES = "PRODUCTION_WHOLE_PIECES";
    public static final String DOCUMENT_TYPE = "MO";
    public static final String SOURCE_TYPE = "PRODUCTION";
    public static final String EVENT_TYPE = "mfg.order.completed";

    public record ComponentInput(UUID variantId, BigDecimal quantity) {
    }

    public record OrderInput(UUID locationId, UUID outputVariantId, BigDecimal plannedQuantity, BigDecimal pieceRate, String remarks,
                             List<ComponentInput> components) {
    }

    public record IssueLine(UUID componentId, UUID stockUnitId, BigDecimal quantity) {
    }

    public record Component(UUID id, int lineNo, UUID variantId, String sku, String productName, String stockUom, String trackingMode,
                            BigDecimal plannedQuantity, BigDecimal issuedQuantity, BigDecimal issuedValue) {
    }

    public record Order(UUID id, String number, UUID locationId, String locationCode, UUID outputVariantId, String outputSku,
                        String outputName, BigDecimal plannedQuantity, BigDecimal pieceRate, String status, String remarks,
                        BigDecimal completedQuantity, BigDecimal materialCost, BigDecimal labourCost, BigDecimal unitCost,
                        Instant completedAt, Instant createdAt, int version, List<Component> components, List<String> outputLabels) {
    }

    public record OrderCompleted(UUID orderId, String number, UUID locationId, UUID outputVariantId, BigDecimal quantity,
                                 BigDecimal materialCost, BigDecimal labourCost, BigDecimal unitCost, LocalDate businessDate) {
    }

    private final JdbcClient jdbc;
    private final ReadModels readModels;
    private final StockPosting posting;
    private final StockUnits units;
    private final DocumentNumbers numbers;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public ProductionService(DataSource dataSource, ReadModels readModels, StockPosting posting, StockUnits units, DocumentNumbers numbers,
                             AuditWriter audit, OutboxWriter outbox, Clock clock) {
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
    public Order create(OrderInput input, UUID actor) {
        Location location = readModels.stockLocation(input.locationId());
        if (!location.isSite()) {
            throw ApiException.unprocessable(ReadModels.LOCATION_NOT_STOCK_HOLDING, "Produce at a site, not at " + location.code());
        }
        Variant output = readModels.activeVariant(input.outputVariantId());
        Instant now = clock.instant();
        UUID id = UuidV7.generate();
        String number = numbers.next(DOCUMENT_TYPE, location.id(), location.code(), BusinessCalendar.businessDate(now));
        jdbc.sql("""
                INSERT INTO production_order (id, number, location_id, output_variant_id, planned_quantity, piece_rate, status, remarks,
                    material_cost, created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :number, :location, :output, :qty, :rate, 'DRAFT', :remarks, 0, :now, :actor, :now, :actor, 0)
                """).param("id", Sql.id(id)).param("number", number).param("location", Sql.id(location.id())).param("output", Sql.id(output.id()))
                .param("qty", input.plannedQuantity()).param("rate", input.pieceRate()).param("remarks", blank(input.remarks()))
                .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        Set<UUID> seen = new HashSet<>();
        int lineNo = 0;
        for (ComponentInput component : input.components()) {
            Variant variant = readModels.activeVariant(component.variantId());
            if (variant.id().equals(output.id()) || !seen.add(variant.id())) {
                throw ApiException.unprocessable(BAD_ISSUE, "Each component must be a different item from the output");
            }
            jdbc.sql("""
                    INSERT INTO production_component (id, order_id, line_no, variant_id, planned_quantity, issued_quantity, issued_value)
                    VALUES (:id, :order, :no, :variant, :qty, 0, 0)
                    """).param("id", Sql.id(UuidV7.generate())).param("order", Sql.id(id)).param("no", ++lineNo)
                    .param("variant", Sql.id(variant.id())).param("qty", component.quantity()).update();
        }
        audit.record(AuditEntry.of("production_order", id, "CREATE", actor, Map.of("number", number), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Order release(UUID id, String ifMatch, UUID actor) {
        lock(id, ifMatch, Set.of("DRAFT"));
        setStatus(id, "RELEASED", actor);
        audit.record(AuditEntry.of("production_order", id, "RELEASE", actor, Map.of("status", "RELEASED"), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Order cancel(UUID id, String ifMatch, UUID actor) {
        Order order = lock(id, ifMatch, Set.of("DRAFT", "RELEASED"));
        setStatus(order.id(), "CANCELLED", actor);
        audit.record(AuditEntry.of("production_order", id, "CANCEL", actor, Map.of("status", "CANCELLED"), CorrelationId.current()));
        return get(id);
    }

    /** Issues materials to the order. Issuing more than planned is allowed (fabric wastage); the value is what it cost. */
    @Transactional
    public Order issue(UUID id, String ifMatch, List<IssueLine> lines, UUID actor) {
        Order order = lock(id, ifMatch, Set.of("RELEASED", "IN_PROGRESS"));
        Map<UUID, Component> components = new HashMap<>();
        order.components().forEach(c -> components.put(c.id(), c));
        List<Movement> movements = new ArrayList<>();
        for (IssueLine line : lines) {
            Component component = components.get(line.componentId());
            if (component == null) {
                throw ApiException.unprocessable(BAD_ISSUE, "Component " + line.componentId() + " is not on this order");
            }
            movements.add(Movement.of(MovementType.PRODUCTION_ISSUE, order.locationId(), component.variantId(), line.stockUnitId(), line.quantity()));
        }
        LocalDate today = BusinessCalendar.businessDate(clock.instant());
        List<LedgerRow> rows = posting.post(new Posting(SOURCE_TYPE, id, order.number(), today, null, actor, movements));
        Map<UUID, BigDecimal[]> byVariant = new HashMap<>();
        for (LedgerRow row : rows) {
            byVariant.computeIfAbsent(row.variantId(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            byVariant.get(row.variantId())[0] = byVariant.get(row.variantId())[0].add(row.quantity().negate());
            byVariant.get(row.variantId())[1] = byVariant.get(row.variantId())[1].add(row.value().negate());
        }
        BigDecimal total = BigDecimal.ZERO;
        for (Component component : order.components()) {
            BigDecimal[] issued = byVariant.get(component.variantId());
            if (issued == null) {
                continue;
            }
            BigDecimal value = issued[1].setScale(2, RoundingMode.HALF_UP);
            total = total.add(value);
            jdbc.sql("UPDATE production_component SET issued_quantity = issued_quantity + :q, issued_value = issued_value + :v WHERE id = :id")
                    .param("q", issued[0]).param("v", value).param("id", Sql.id(component.id())).update();
        }
        jdbc.sql("""
                UPDATE production_order SET status = 'IN_PROGRESS', material_cost = material_cost + :v, updated_at = :now, updated_by = :actor,
                    version = version + 1 WHERE id = :id
                """).param("v", total).param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
        audit.record(AuditEntry.of("production_order", id, "ISSUE", actor, Map.of("value", total), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Order complete(UUID id, String ifMatch, BigDecimal quantity, UUID actor) {
        Order order = lock(id, ifMatch, Set.of("IN_PROGRESS"));
        if (order.materialCost().signum() == 0 && order.components().stream().allMatch(c -> c.issuedQuantity().signum() == 0)) {
            throw ApiException.unprocessable(NOTHING_ISSUED, "Issue materials before completing the order");
        }
        Variant output = readModels.variant(order.outputVariantId());
        if ("PIECE".equals(output.trackingMode()) && quantity.stripTrailingZeros().scale() > 0) {
            throw ApiException.unprocessable(WHOLE_PIECES, output.sku() + " is counted in whole pieces");
        }
        BigDecimal labour = order.pieceRate().multiply(quantity).setScale(2, RoundingMode.HALF_UP);
        BigDecimal unitCost = order.materialCost().add(labour).divide(quantity, 4, RoundingMode.HALF_UP);
        List<Movement> movements = new ArrayList<>();
        if ("PIECE".equals(output.trackingMode())) {
            for (int i = 0; i < quantity.intValueExact(); i++) {
                UUID unit = units.create(output, null, order.number(), BigDecimal.ONE, unitCost, SOURCE_TYPE, id).id();
                movements.add(new Movement(MovementType.PRODUCTION_RECEIPT, order.locationId(), output.id(), unit, BigDecimal.ONE, unitCost));
            }
        } else if (output.tracked()) {
            UUID unit = units.create(output, null, order.number(), quantity, unitCost, SOURCE_TYPE, id).id();
            movements.add(new Movement(MovementType.PRODUCTION_RECEIPT, order.locationId(), output.id(), unit, quantity, unitCost));
        } else {
            movements.add(new Movement(MovementType.PRODUCTION_RECEIPT, order.locationId(), output.id(), null, quantity, unitCost));
        }
        Instant now = clock.instant();
        LocalDate today = BusinessCalendar.businessDate(now);
        posting.post(new Posting(SOURCE_TYPE, id, order.number(), today, null, actor, movements));
        jdbc.sql("""
                UPDATE production_order SET status = 'COMPLETED', completed_quantity = :q, labour_cost = :labour, unit_cost = :cost,
                    completed_by = :actor, completed_at = :now, updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("q", quantity).param("labour", labour).param("cost", unitCost).param("actor", Sql.id(actor)).param("now", Sql.ts(now))
                .param("id", Sql.id(id)).update();
        String correlationId = CorrelationId.current();
        audit.record(AuditEntry.of("production_order", id, "COMPLETE", actor, Map.of("quantity", quantity, "unitCost", unitCost), correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "production_order", id, order.locationId().toString(), new OrderCompleted(id, order.number(),
                order.locationId(), output.id(), quantity, order.materialCost(), labour, unitCost, today)), correlationId);
        return get(id);
    }

    private void setStatus(UUID id, String status, UUID actor) {
        jdbc.sql("UPDATE production_order SET status = :s, updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id")
                .param("s", status).param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).param("id", Sql.id(id)).update();
    }

    private Order lock(UUID id, String ifMatch, Set<String> allowed) {
        int version = jdbc.sql("SELECT version FROM production_order WHERE id = :id FOR UPDATE").param("id", Sql.id(id)).query(Integer.class)
                .optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No production order " + id));
        EntityTags.check(ifMatch, version);
        Order order = get(id);
        if (!allowed.contains(order.status())) {
            throw ApiException.conflict(WRONG_STATUS, "The production order is " + order.status());
        }
        return order;
    }

    private static final String SELECT = """
            SELECT o.*, l.code AS location_code, v.sku AS output_sku, v.product_name AS output_name FROM production_order o
            JOIN rm_location l ON l.id = o.location_id JOIN rm_variant v ON v.id = o.output_variant_id
            """;

    private static Order header(ResultSet rs, int n) throws SQLException {
        return new Order(Sql.uuid(rs, "id"), rs.getString("number"), Sql.uuid(rs, "location_id"), rs.getString("location_code"),
                Sql.uuid(rs, "output_variant_id"), rs.getString("output_sku"), rs.getString("output_name"), rs.getBigDecimal("planned_quantity"),
                rs.getBigDecimal("piece_rate"), rs.getString("status"), rs.getString("remarks"), rs.getBigDecimal("completed_quantity"),
                rs.getBigDecimal("material_cost"), rs.getBigDecimal("labour_cost"), rs.getBigDecimal("unit_cost"), Sql.instant(rs, "completed_at"),
                Sql.instant(rs, "created_at"), rs.getInt("version"), List.of(), List.of());
    }

    @Transactional(readOnly = true)
    public Order get(UUID id) {
        Order h = jdbc.sql(SELECT + " WHERE o.id = :id").param("id", Sql.id(id)).query(ProductionService::header).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No production order " + id));
        List<Component> components = jdbc.sql("""
                SELECT c.*, v.sku, v.product_name, v.stock_uom, v.tracking_mode FROM production_component c JOIN rm_variant v ON v.id = c.variant_id
                WHERE c.order_id = :id ORDER BY c.line_no
                """).param("id", Sql.id(id)).query((rs, n) -> new Component(Sql.uuid(rs, "id"), rs.getInt("line_no"), Sql.uuid(rs, "variant_id"),
                rs.getString("sku"), rs.getString("product_name"), rs.getString("stock_uom"), rs.getString("tracking_mode"),
                rs.getBigDecimal("planned_quantity"), rs.getBigDecimal("issued_quantity"), rs.getBigDecimal("issued_value"))).list();
        List<String> labels = units.bySource(SOURCE_TYPE, id).stream().filter(u -> u.variantId().equals(h.outputVariantId()))
                .map(StockUnits.StockUnit::label).toList();
        return new Order(h.id(), h.number(), h.locationId(), h.locationCode(), h.outputVariantId(), h.outputSku(), h.outputName(),
                h.plannedQuantity(), h.pieceRate(), h.status(), h.remarks(), h.completedQuantity(), h.materialCost(), h.labourCost(), h.unitCost(),
                h.completedAt(), h.createdAt(), h.version(), components, labels);
    }

    @Transactional(readOnly = true)
    public PageResult<Order> list(UUID locationId, String status, List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            where.append(" AND o.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND o.status IN (:status)");
            params.put("status", List.of(status.split(",")));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND o.location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM production_order o" + where).params(params).query(Long.class).single();
        List<Order> rows = jdbc.sql(SELECT + where + " ORDER BY o.created_at DESC LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(ProductionService::header).list();
        return PageResult.of(rows, page, size, total);
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
