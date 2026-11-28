package com.saravanan.erp.inventorysales.stock;

import com.saravanan.erp.inventorysales.readmodel.ReadModels.Variant;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rolls, pieces and lots (Phase 3 decision: stock units ROLL, PIECE, LOT). Each gets an EAN-13 label from the
 * {@code 22} range (decision D6) when it is created: at GRN, opening stock, production or a roll split.
 */
@Service
public class StockUnits {

    public static final String LABEL_PREFIX = "22";
    public static final long MAX_COUNTER = 9_999_999_999L;

    public record StockUnit(UUID id, String label, UUID variantId, String unitType, UUID parentUnitId, String lotNumber,
                            BigDecimal initialQuantity, BigDecimal unitCost, String sourceType, UUID sourceId, Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final Clock clock;

    public StockUnits(DataSource dataSource, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.clock = clock;
    }

    static StockUnit map(ResultSet rs, int n) throws SQLException {
        return new StockUnit(Sql.uuid(rs, "id"), rs.getString("label_code"), Sql.uuid(rs, "variant_id"), rs.getString("unit_type"),
                Sql.uuid(rs, "parent_unit_id"), rs.getString("lot_number"), rs.getBigDecimal("initial_quantity"),
                rs.getBigDecimal("unit_cost"), rs.getString("source_type"), Sql.uuid(rs, "source_id"), Sql.instant(rs, "created_at"));
    }

    /** Creates a unit of a tracked variant with a new label. Post its receipt in the same transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public StockUnit create(Variant variant, UUID parentUnitId, String lotNumber, BigDecimal quantity, BigDecimal unitCost,
                            String sourceType, UUID sourceId) {
        return create(variant, parentUnitId, lotNumber, quantity, unitCost, sourceType, sourceId, null);
    }

    /** As above, recording the source document's line or unit id ({@code sourceRef}) for later lookups. */
    @Transactional(propagation = Propagation.MANDATORY)
    public StockUnit create(Variant variant, UUID parentUnitId, String lotNumber, BigDecimal quantity, BigDecimal unitCost,
                            String sourceType, UUID sourceId, UUID sourceRef) {
        if (!variant.tracked()) {
            throw new IllegalArgumentException(variant.sku() + " is not tracked by unit");
        }
        UUID id = UuidV7.generate();
        String label = nextLabel();
        Instant now = clock.instant();
        BigDecimal cost = unitCost.setScale(4, RoundingMode.HALF_UP);
        jdbc.sql("""
                INSERT INTO stock_unit (id, label_code, variant_id, unit_type, parent_unit_id, lot_number, initial_quantity, unit_cost,
                    source_type, source_id, source_ref, created_at)
                VALUES (:id, :label, :variant, :type, :parent, :lot, :qty, :cost, :stype, :sid, :sref, :now)
                """).param("id", Sql.id(id)).param("label", label).param("variant", Sql.id(variant.id()))
                .param("type", variant.trackingMode()).param("parent", Sql.id(parentUnitId)).param("lot", lotNumber)
                .param("qty", quantity).param("cost", cost).param("stype", sourceType).param("sid", Sql.id(sourceId))
                .param("sref", Sql.id(sourceRef)).param("now", Sql.ts(now)).update();
        return new StockUnit(id, label, variant.id(), variant.trackingMode(), parentUnitId, lotNumber, quantity, cost, sourceType,
                sourceId, now);
    }

    public Optional<StockUnit> find(UUID id) {
        return jdbc.sql("SELECT * FROM stock_unit WHERE id = :id").param("id", Sql.id(id)).query(StockUnits::map).optional();
    }

    public Optional<StockUnit> byLabel(String label) {
        return jdbc.sql("SELECT * FROM stock_unit WHERE label_code = :label").param("label", label).query(StockUnits::map).optional();
    }

    public Optional<StockUnit> bySourceRef(String sourceType, UUID sourceRef) {
        return jdbc.sql("SELECT * FROM stock_unit WHERE source_type = :t AND source_ref = :r").param("t", sourceType)
                .param("r", Sql.id(sourceRef)).query(StockUnits::map).optional();
    }

    public java.util.List<StockUnit> bySource(String sourceType, UUID sourceId) {
        return jdbc.sql("SELECT * FROM stock_unit WHERE source_type = :t AND source_id = :s ORDER BY label_code")
                .param("t", sourceType).param("s", Sql.id(sourceId)).query(StockUnits::map).list();
    }

    private String nextLabel() {
        long counter = jdbc.sql("SELECT next_value FROM label_counter WHERE prefix = :p FOR UPDATE").param("p", LABEL_PREFIX)
                .query(Long.class).single();
        if (counter > MAX_COUNTER) {
            throw new IllegalStateException("The stock label range is used up");
        }
        jdbc.sql("UPDATE label_counter SET next_value = next_value + 1, updated_at = :now WHERE prefix = :p")
                .param("now", Sql.ts(clock.instant())).param("p", LABEL_PREFIX).update();
        return ean13(LABEL_PREFIX, counter);
    }

    /** Prefix, ten-digit counter and the GS1 mod-10 check digit. */
    static String ean13(String prefix, long counter) {
        String body = prefix + String.format("%010d", counter);
        int sum = 0;
        for (int i = 0; i < body.length(); i++) {
            int digit = body.charAt(body.length() - 1 - i) - '0';
            sum += i % 2 == 0 ? digit * 3 : digit;
        }
        return body + (10 - sum % 10) % 10;
    }
}
