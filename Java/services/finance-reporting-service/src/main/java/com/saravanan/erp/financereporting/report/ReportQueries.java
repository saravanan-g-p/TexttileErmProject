package com.saravanan.erp.financereporting.report;

import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Sales, receipts, day close and production reports from the registers. Location scope applies (null is all). */
@Component
public class ReportQueries {

    public record SalesDay(LocalDate businessDate, UUID locationId, String locationCode, long bills, long cancelled, long returns,
                           BigDecimal grossSales, BigDecimal discounts, BigDecimal billNet, BigDecimal cancellations, BigDecimal returnsAmount,
                           BigDecimal netSales, BigDecimal costOfSales, BigDecimal grossMargin, BigDecimal marginPercent) {
    }

    public record SalesSummary(LocalDate from, LocalDate to, List<SalesDay> days, BigDecimal netSales, BigDecimal costOfSales,
                               BigDecimal grossMargin) {
    }

    public record MethodTotal(String methodCode, BigDecimal received, BigDecimal refunded, BigDecimal net) {
    }

    public record RegisterRow(String docType, String number, LocalDate businessDate, UUID locationId, String locationCode, BigDecimal gross,
                              BigDecimal discount, BigDecimal roundOff, BigDecimal net, BigDecimal cost, String refundMode) {
    }

    public record DayClose(UUID locationId, String locationCode, LocalDate businessDate, long billCount, BigDecimal netSales,
                           BigDecimal returnsAmount, BigDecimal cashInHand, BigDecimal registerNet, boolean matches) {
    }

    public record ProductionRow(String number, LocalDate businessDate, UUID locationId, String locationCode, UUID outputVariantId,
                                BigDecimal quantity, BigDecimal materialCost, BigDecimal labourCost, BigDecimal unitCost) {
    }

    private final JdbcClient jdbc;

    public ReportQueries(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public SalesSummary salesSummary(LocalDate from, LocalDate to, UUID locationId, List<UUID> scope) {
        Filter f = filter("r", from, to, locationId, scope);
        if (f == null) {
            return new SalesSummary(from, to, List.of(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        List<SalesDay> days = jdbc.sql("""
                SELECT r.business_date, r.location_id, l.code,
                    SUM(r.doc_type = 'BILL') AS bills, SUM(r.doc_type = 'BILL_CANCEL') AS cancelled, SUM(r.doc_type = 'SALES_RETURN') AS returns,
                    SUM(IF(r.doc_type = 'BILL', r.gross_amount, 0)) AS gross, SUM(IF(r.doc_type = 'BILL', r.discount_amount, 0)) AS discounts,
                    SUM(IF(r.doc_type = 'BILL', r.net_amount, 0)) AS bill_net, SUM(IF(r.doc_type = 'BILL_CANCEL', r.net_amount, 0)) AS cancels,
                    SUM(IF(r.doc_type = 'SALES_RETURN', r.net_amount, 0)) AS returns_amount, SUM(r.net_amount) AS net, SUM(r.cost_value) AS cost
                FROM sales_register r LEFT JOIN rm_location l ON l.id = r.location_id""" + f.where()
                + " GROUP BY r.business_date, r.location_id, l.code ORDER BY r.business_date, l.code")
                .params(f.params()).query((rs, n) -> {
                    BigDecimal net = rs.getBigDecimal("net");
                    BigDecimal cost = rs.getBigDecimal("cost");
                    BigDecimal margin = net.subtract(cost);
                    return new SalesDay(Sql.date(rs, "business_date"), Sql.uuid(rs, "location_id"), rs.getString("code"), rs.getLong("bills"),
                            rs.getLong("cancelled"), rs.getLong("returns"), rs.getBigDecimal("gross"), rs.getBigDecimal("discounts"),
                            rs.getBigDecimal("bill_net"), rs.getBigDecimal("cancels"), rs.getBigDecimal("returns_amount"), net, cost, margin,
                            percent(margin, net));
                }).list();
        BigDecimal net = days.stream().map(SalesDay::netSales).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cost = days.stream().map(SalesDay::costOfSales).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SalesSummary(from, to, days, net, cost, net.subtract(cost));
    }

    public List<MethodTotal> receipts(LocalDate from, LocalDate to, UUID locationId, List<UUID> scope) {
        Filter f = filter("r", from, to, locationId, scope);
        if (f == null) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT r.method_code, SUM(GREATEST(r.amount, 0)) AS received, SUM(LEAST(r.amount, 0)) AS refunded, SUM(r.amount) AS net
                FROM sales_receipt r""" + f.where() + " GROUP BY r.method_code ORDER BY r.method_code")
                .params(f.params()).query((rs, n) -> new MethodTotal(rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3).negate(),
                        rs.getBigDecimal(4))).list();
    }

    public List<RegisterRow> salesRegister(LocalDate from, LocalDate to, UUID locationId, List<UUID> scope) {
        Filter f = filter("r", from, to, locationId, scope);
        if (f == null) {
            return List.of();
        }
        return jdbc.sql("SELECT r.*, l.code FROM sales_register r LEFT JOIN rm_location l ON l.id = r.location_id" + f.where()
                + " ORDER BY r.business_date, r.created_at, r.id LIMIT 5000")
                .params(f.params()).query((rs, n) -> new RegisterRow(rs.getString("doc_type"), rs.getString("number"), Sql.date(rs, "business_date"),
                        Sql.uuid(rs, "location_id"), rs.getString("code"), rs.getBigDecimal("gross_amount"), rs.getBigDecimal("discount_amount"),
                        rs.getBigDecimal("round_off"), rs.getBigDecimal("net_amount"), rs.getBigDecimal("cost_value"), rs.getString("refund_mode")))
                .list();
    }

    /** Closed days against the register, so a day whose figures differ from the bills received stands out. */
    public List<DayClose> dayCloses(LocalDate from, LocalDate to, UUID locationId, List<UUID> scope) {
        Filter f = filter("d", from, to, locationId, scope);
        if (f == null) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT d.*, l.code, (SELECT COALESCE(SUM(r.net_amount), 0) FROM sales_register r WHERE r.location_id = d.location_id
                    AND r.business_date = d.business_date AND r.doc_type IN ('BILL', 'BILL_CANCEL')) AS register_net
                FROM sales_day_close d LEFT JOIN rm_location l ON l.id = d.location_id""" + f.where() + " ORDER BY d.business_date, l.code")
                .params(f.params()).query((rs, n) -> {
                    BigDecimal net = rs.getBigDecimal("net_sales");
                    BigDecimal register = rs.getBigDecimal("register_net");
                    return new DayClose(Sql.uuid(rs, "location_id"), rs.getString("code"), Sql.date(rs, "business_date"), rs.getLong("bill_count"),
                            net, rs.getBigDecimal("returns_amount"), rs.getBigDecimal("cash_in_hand"), register, net.compareTo(register) == 0);
                }).list();
    }

    public List<ProductionRow> production(LocalDate from, LocalDate to, UUID locationId, List<UUID> scope) {
        Filter f = filter("p", from, to, locationId, scope);
        if (f == null) {
            return List.of();
        }
        return jdbc.sql("SELECT p.*, l.code FROM production_register p LEFT JOIN rm_location l ON l.id = p.location_id" + f.where()
                + " ORDER BY p.business_date, p.number")
                .params(f.params()).query((rs, n) -> new ProductionRow(rs.getString("number"), Sql.date(rs, "business_date"),
                        Sql.uuid(rs, "location_id"), rs.getString("code"), Sql.uuid(rs, "output_variant_id"), rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("material_cost"), rs.getBigDecimal("labour_cost"), rs.getBigDecimal("unit_cost"))).list();
    }

    private record Filter(String where, Map<String, Object> params) {
    }

    /** The date, location and scope filter on {@code alias}; null when the scope allows no location. */
    private static Filter filter(String alias, LocalDate from, LocalDate to, UUID locationId, List<UUID> scope) {
        if (scope != null && scope.isEmpty()) {
            return null;
        }
        StringBuilder where = new StringBuilder(" WHERE " + alias + ".business_date BETWEEN :from AND :to");
        Map<String, Object> params = new HashMap<>();
        params.put("from", Sql.date(from));
        params.put("to", Sql.date(to));
        if (locationId != null) {
            where.append(" AND ").append(alias).append(".location_id = :location");
            params.put("location", Sql.id(locationId));
        }
        if (scope != null) {
            where.append(" AND ").append(alias).append(".location_id IN (:scope)");
            params.put("scope", Sql.ids(scope));
        }
        return new Filter(where.toString(), params);
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? BigDecimal.ZERO : part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, RoundingMode.HALF_UP);
    }
}
