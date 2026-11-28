package com.saravanan.erp.inventorysales.stock;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Location;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Variant;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only code that writes stock (Phase 3, Section 5). Each call posts all movements of one document in the
 * caller's transaction: balances change with conditional updates, so stock can never go below zero, and every
 * movement appends one ledger row with its cost and the balance after it.
 *
 * <p>[PROVISIONAL] Valuation: tracked rolls, pieces and lots move at their own unit cost (roll cost per roll);
 * untracked goods move at the variant's moving weighted average, which receipts recalculate. Internal moves
 * (transfers, roll splits) do not change the average.
 *
 * <p>Locks are taken in variant, location and unit order, so two postings touching the same items cannot
 * deadlock.
 */
@Service
public class StockPosting {

    public static final String INSUFFICIENT_STOCK = "INSUFFICIENT_STOCK";
    public static final String STOCK_UNIT_REQUIRED = "STOCK_UNIT_REQUIRED";
    public static final String STOCK_UNIT_NOT_ALLOWED = "STOCK_UNIT_NOT_ALLOWED";
    public static final String STOCK_UNIT_NOT_FOUND = "STOCK_UNIT_NOT_FOUND";
    public static final String STOCK_UNIT_MISMATCH = "STOCK_UNIT_MISMATCH";
    public static final String COST_REQUIRED = "COST_REQUIRED";

    /** Key of the balance row of untracked goods. */
    public static final UUID NO_UNIT = new UUID(0, 0);

    private static final int COST_SCALE = 4;

    private final JdbcClient jdbc;
    private final ReadModels readModels;
    private final Clock clock;

    public StockPosting(DataSource dataSource, ReadModels readModels, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readModels = readModels;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<LedgerRow> post(Posting posting) {
        Instant now = clock.instant();
        LocalDate businessDate = posting.businessDate() != null ? posting.businessDate() : BusinessCalendar.businessDate(now);
        String correlationId = CorrelationId.current();
        List<Movement> ordered = new ArrayList<>(posting.movements());
        ordered.sort(Comparator.comparing(Movement::variantId).thenComparing(Movement::locationId)
                .thenComparing(m -> m.stockUnitId() == null ? NO_UNIT : m.stockUnitId()));
        List<LedgerRow> rows = new ArrayList<>();
        for (Movement movement : ordered) {
            rows.add(apply(posting, movement, now, businessDate, correlationId));
        }
        return rows;
    }

    private LedgerRow apply(Posting posting, Movement m, Instant now, LocalDate businessDate, String correlationId) {
        Variant variant = readModels.variant(m.variantId());
        Location location = readModels.location(m.locationId());
        if (!location.stockHolding() || (m.type().receipt() && !location.active())) {
            throw ApiException.unprocessable(ReadModels.LOCATION_NOT_STOCK_HOLDING, "Location " + location.code() + " cannot receive stock");
        }
        BigDecimal unitCost;
        UUID unitKey;
        if (variant.tracked()) {
            if (m.stockUnitId() == null) {
                throw ApiException.unprocessable(STOCK_UNIT_REQUIRED, variant.sku() + " is tracked by " + variant.trackingMode()
                        + ": name the roll, piece or lot");
            }
            unitCost = unitCost(m.stockUnitId(), variant);
            unitKey = m.stockUnitId();
        } else {
            if (m.stockUnitId() != null) {
                throw ApiException.unprocessable(STOCK_UNIT_NOT_ALLOWED, variant.sku() + " is not tracked by unit");
            }
            unitCost = null;
            unitKey = NO_UNIT;
        }
        Timestamp ts = Sql.ts(now);
        byte[] variantId = Sql.id(m.variantId());
        jdbc.sql("INSERT IGNORE INTO variant_cost (variant_id, quantity, total_value, average_cost, updated_at) VALUES (:v, 0, 0, 0, :now)")
                .param("v", variantId).param("now", ts).update();
        BigDecimal[] cost = jdbc.sql("SELECT quantity, total_value, average_cost FROM variant_cost WHERE variant_id = :v FOR UPDATE")
                .param("v", variantId).query((rs, n) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)})
                .single();
        if (unitCost == null) {
            if (m.type().receipt() && !m.type().internal() && m.unitCost() != null) {
                unitCost = m.unitCost();
            } else {
                unitCost = cost[2];
            }
        }
        unitCost = unitCost.setScale(COST_SCALE, RoundingMode.HALF_UP);

        byte[] locationId = Sql.id(m.locationId());
        byte[] key = Sql.id(unitKey);
        BigDecimal quantity = m.quantity();
        if (m.type().receipt()) {
            jdbc.sql("""
                    INSERT INTO stock_balance (location_id, variant_id, stock_unit_key, quantity, updated_at)
                    VALUES (:l, :v, :k, :q, :now) AS n
                    ON DUPLICATE KEY UPDATE quantity = stock_balance.quantity + n.quantity, updated_at = n.updated_at
                    """).param("l", locationId).param("v", variantId).param("k", key).param("q", quantity).param("now", ts).update();
        } else {
            int changed = jdbc.sql("""
                    UPDATE stock_balance SET quantity = quantity - :q, updated_at = :now
                    WHERE location_id = :l AND variant_id = :v AND stock_unit_key = :k AND quantity >= :q
                    """).param("q", quantity).param("now", ts).param("l", locationId).param("v", variantId).param("k", key).update();
            if (changed == 0) {
                BigDecimal available = balance(m.locationId(), m.variantId(), unitKey);
                throw ApiException.unprocessable(INSUFFICIENT_STOCK, "Only " + available.stripTrailingZeros().toPlainString() + " "
                        + variant.stockUom() + " of " + variant.sku() + " at " + location.code() + ", " + quantity.stripTrailingZeros().toPlainString()
                        + " needed");
            }
        }
        BigDecimal after = balance(m.locationId(), m.variantId(), unitKey);
        BigDecimal signed = m.signedQuantity();
        BigDecimal value = signed.multiply(unitCost).setScale(COST_SCALE, RoundingMode.HALF_UP);

        if (!m.type().internal()) {
            BigDecimal newQuantity = cost[0].add(signed);
            BigDecimal newTotal = cost[1].add(value);
            BigDecimal average = cost[2];
            if (newQuantity.signum() <= 0) {
                newQuantity = BigDecimal.ZERO;
                newTotal = BigDecimal.ZERO;
            } else {
                if (newTotal.signum() < 0) {
                    newTotal = BigDecimal.ZERO;
                }
                average = newTotal.divide(newQuantity, COST_SCALE, RoundingMode.HALF_UP);
            }
            jdbc.sql("UPDATE variant_cost SET quantity = :q, total_value = :t, average_cost = :a, updated_at = :now WHERE variant_id = :v")
                    .param("q", newQuantity).param("t", newTotal).param("a", average).param("now", ts).param("v", variantId).update();
        }

        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO stock_ledger (id, posted_at, business_date, location_id, variant_id, stock_unit_id, movement_type, quantity,
                    unit_cost, value, balance_after, source_type, source_id, source_number, reason_code, created_by, correlation_id)
                VALUES (:id, :now, :date, :l, :v, :unit, :type, :q, :cost, :value, :after, :stype, :sid, :snumber, :reason, :actor, :corr)
                """)
                .param("id", Sql.id(id)).param("now", ts).param("date", Sql.date(businessDate)).param("l", locationId)
                .param("v", variantId).param("unit", Sql.id(m.stockUnitId())).param("type", m.type().name()).param("q", signed)
                .param("cost", unitCost).param("value", value).param("after", after).param("stype", posting.sourceType())
                .param("sid", Sql.id(posting.sourceId())).param("snumber", posting.sourceNumber()).param("reason", posting.reasonCode())
                .param("actor", Sql.id(posting.actorId())).param("corr", correlationId).update();
        return new LedgerRow(id, now, businessDate, m.locationId(), m.variantId(), m.stockUnitId(), m.type().name(), signed, unitCost,
                value, after, posting.sourceType(), posting.sourceId(), posting.sourceNumber(), posting.reasonCode());
    }

    /** Quantity on hand of one balance row; zero when there is none. */
    public BigDecimal balance(UUID locationId, UUID variantId, UUID unitKey) {
        return jdbc.sql("SELECT quantity FROM stock_balance WHERE location_id = :l AND variant_id = :v AND stock_unit_key = :k")
                .param("l", Sql.id(locationId)).param("v", Sql.id(variantId)).param("k", Sql.id(unitKey == null ? NO_UNIT : unitKey))
                .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    /** The current moving average cost of a variant (zero before its first receipt). */
    public BigDecimal averageCost(UUID variantId) {
        return jdbc.sql("SELECT average_cost FROM variant_cost WHERE variant_id = :v").param("v", Sql.id(variantId))
                .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    private BigDecimal unitCost(UUID unitId, Variant variant) {
        Object[] unit = jdbc.sql("SELECT variant_id, unit_cost FROM stock_unit WHERE id = :id").param("id", Sql.id(unitId))
                .query((rs, n) -> new Object[] {Sql.uuid(rs, "variant_id"), rs.getBigDecimal("unit_cost")}).optional()
                .orElseThrow(() -> ApiException.unprocessable(STOCK_UNIT_NOT_FOUND, "No stock unit " + unitId));
        if (!variant.id().equals(unit[0])) {
            throw ApiException.unprocessable(STOCK_UNIT_MISMATCH, "Stock unit " + unitId + " is not " + variant.sku());
        }
        return (BigDecimal) unit[1];
    }
}
