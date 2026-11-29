package com.saravanan.erp.inventorysales.stock;

import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.PageResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock enquiry: on-hand by location and item, stock units, the stock card and valuation. */
@Service
public class StockQueries {

    public record BalanceRow(UUID locationId, String locationCode, String locationType, UUID variantId, String sku,
                             String productName, String sizeCode, String colourCode, String stockUom, String trackingMode,
                             UUID stockUnitId, String label, BigDecimal quantity, BigDecimal unitCost, BigDecimal value,
                             Instant updatedAt) {
    }

    public record UnitPlace(UUID locationId, String locationCode, BigDecimal quantity) {
    }

    public record UnitView(StockUnits.StockUnit unit, String sku, String productName, List<UnitPlace> onHand) {
    }

    public record ValuationRow(UUID variantId, String sku, String productName, BigDecimal quantity, BigDecimal averageCost,
                               BigDecimal value) {
    }

    private final JdbcClient jdbc;

    public StockQueries(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    /**
     * On-hand rows. {@code scope} limits to sites (and their sub-locations) the user may see; null means all.
     * Zero rows are hidden unless asked for.
     */
    @Transactional(readOnly = true)
    public PageResult<BalanceRow> balances(UUID locationId, UUID variantId, String query, boolean includeZero, List<UUID> scope,
                                           int page, int size) {
        StringBuilder where = new StringBuilder("1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (!includeZero) {
            where.append(" AND b.quantity > 0");
        }
        if (locationId != null) {
            where.append(" AND b.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (variantId != null) {
            where.append(" AND b.variant_id = :variant");
            params.put("variant", Sql.id(variantId));
        }
        if (query != null && !query.isBlank()) {
            where.append(" AND (v.sku LIKE :sku OR v.product_name LIKE :name OR u.label_code = :label)");
            params.put("sku", Sql.prefix(query.toUpperCase(Locale.ROOT)));
            params.put("name", Sql.contains(query));
            params.put("label", query.strip());
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND l.site_location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        String from = """
                FROM stock_balance b
                JOIN rm_variant v ON v.id = b.variant_id
                JOIN rm_location l ON l.id = b.location_id
                LEFT JOIN stock_unit u ON u.id = b.stock_unit_key
                LEFT JOIN variant_cost c ON c.variant_id = b.variant_id
                WHERE\s""" + where;
        long total = jdbc.sql("SELECT COUNT(*) " + from).params(params).query(Long.class).single();
        List<BalanceRow> rows = jdbc.sql("""
                SELECT b.location_id, l.code AS location_code, l.location_type, b.variant_id, v.sku, v.product_name, v.size_code,
                    v.colour_code, v.stock_uom, v.tracking_mode, u.id AS unit_id, u.label_code, b.quantity,
                    COALESCE(u.unit_cost, c.average_cost, 0) AS unit_cost, b.updated_at
                """ + from + " ORDER BY l.code, v.sku, u.label_code LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> {
                    BigDecimal quantity = rs.getBigDecimal("quantity");
                    BigDecimal cost = rs.getBigDecimal("unit_cost");
                    return new BalanceRow(Sql.uuid(rs, "location_id"), rs.getString("location_code"), rs.getString("location_type"),
                            Sql.uuid(rs, "variant_id"), rs.getString("sku"), rs.getString("product_name"), rs.getString("size_code"),
                            rs.getString("colour_code"), rs.getString("stock_uom"), rs.getString("tracking_mode"),
                            Sql.uuid(rs, "unit_id"), rs.getString("label_code"), quantity, cost,
                            quantity.multiply(cost).setScale(2, java.math.RoundingMode.HALF_UP), Sql.instant(rs, "updated_at"));
                }).list();
        return PageResult.of(rows, page, size, total);
    }

    @Transactional(readOnly = true)
    public java.util.Optional<UnitView> unit(String label) {
        return jdbc.sql("SELECT u.*, v.sku, v.product_name FROM stock_unit u JOIN rm_variant v ON v.id = u.variant_id WHERE u.label_code = :label")
                .param("label", label)
                .query((rs, n) -> new UnitView(StockUnits.map(rs, n), rs.getString("sku"), rs.getString("product_name"), List.of()))
                .optional()
                .map(view -> new UnitView(view.unit(), view.sku(), view.productName(), jdbc.sql("""
                        SELECT b.location_id, l.code, b.quantity FROM stock_balance b JOIN rm_location l ON l.id = b.location_id
                        WHERE b.stock_unit_key = :unit AND b.quantity > 0 ORDER BY l.code
                        """).param("unit", Sql.id(view.unit().id()))
                        .query((rs, n) -> new UnitPlace(Sql.uuid(rs, "location_id"), rs.getString("code"), rs.getBigDecimal("quantity")))
                        .list()));
    }

    /** The stock card: ledger rows for an item, newest first. */
    @Transactional(readOnly = true)
    public PageResult<LedgerRow> ledger(UUID variantId, UUID locationId, UUID stockUnitId, LocalDate from, LocalDate to,
                                        List<UUID> scope, int page, int size) {
        StringBuilder where = new StringBuilder("1 = 1");
        Map<String, Object> params = new HashMap<>();
        if (variantId != null) {
            where.append(" AND s.variant_id = :variant");
            params.put("variant", Sql.id(variantId));
        }
        if (locationId != null) {
            where.append(" AND s.location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (stockUnitId != null) {
            where.append(" AND s.stock_unit_id = :unit");
            params.put("unit", Sql.id(stockUnitId));
        }
        if (from != null) {
            where.append(" AND s.business_date >= :from");
            params.put("from", Sql.date(from));
        }
        if (to != null) {
            where.append(" AND s.business_date <= :to");
            params.put("to", Sql.date(to));
        }
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResult.of(List.of(), page, size, 0);
            }
            where.append(" AND l.site_location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        String from2 = " FROM stock_ledger s JOIN rm_location l ON l.id = s.location_id WHERE " + where;
        long total = jdbc.sql("SELECT COUNT(*)" + from2).params(params).query(Long.class).single();
        List<LedgerRow> rows = jdbc.sql("SELECT s.*" + from2 + " ORDER BY s.posted_at DESC, s.id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> new LedgerRow(Sql.uuid(rs, "id"), Sql.instant(rs, "posted_at"), Sql.date(rs, "business_date"),
                        Sql.uuid(rs, "location_id"), Sql.uuid(rs, "variant_id"), Sql.uuid(rs, "stock_unit_id"), rs.getString("movement_type"),
                        rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_cost"), rs.getBigDecimal("value"),
                        rs.getBigDecimal("balance_after"), rs.getString("source_type"), Sql.uuid(rs, "source_id"),
                        rs.getString("source_number"), rs.getString("reason_code")))
                .list();
        return PageResult.of(rows, page, size, total);
    }

    /** [PROVISIONAL] Company-wide stock value per variant at the moving average (or the sum of unit costs). */
    @Transactional(readOnly = true)
    public List<ValuationRow> valuation() {
        return jdbc.sql("""
                SELECT c.variant_id, v.sku, v.product_name, c.quantity, c.average_cost, c.total_value
                FROM variant_cost c JOIN rm_variant v ON v.id = c.variant_id WHERE c.quantity > 0 ORDER BY v.sku
                """).query((rs, n) -> new ValuationRow(Sql.uuid(rs, "variant_id"), rs.getString("sku"), rs.getString("product_name"),
                rs.getBigDecimal("quantity"), rs.getBigDecimal("average_cost"),
                rs.getBigDecimal("total_value").setScale(2, java.math.RoundingMode.HALF_UP))).list();
    }
}
