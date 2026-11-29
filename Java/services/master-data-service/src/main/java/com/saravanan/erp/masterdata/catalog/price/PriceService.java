package com.saravanan.erp.masterdata.catalog.price;

import com.saravanan.erp.masterdata.catalog.price.PriceController.PriceEntry;
import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Selling prices. Rows are never changed: a new price is a new row with its effective date, so the price on
 * any past bill can be explained. A location price wins over the all-locations price. A price can be set
 * for today or a later date, never backdated, and never above the variant's MRP.
 *
 * <p>Each row is published as {@code catalog.price.changed.v1}; the POS keeps all rows and picks by date.
 */
@Service
public class PriceService {

    public static final String VARIANT_NOT_FOUND = "VARIANT_NOT_FOUND";
    public static final String LOCATION_NOT_FOUND = "LOCATION_NOT_FOUND";
    public static final String ABOVE_MRP = "PRICE_ABOVE_MRP";
    public static final String BACKDATED = "PRICE_BACKDATED";
    public static final String DUPLICATE = "PRICE_ALREADY_SET";
    public static final String EVENT_TYPE = "catalog.price.changed";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public PriceService(DataSource dataSource, AuditWriter audit, OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record Price(UUID id, UUID variantId, UUID locationId, BigDecimal price, LocalDate effectiveFrom, Instant createdAt) {
    }

    public record PriceListRow(UUID variantId, String sku, String productName, String sizeCode, String colourCode,
                               BigDecimal mrp, BigDecimal basePrice, LocalDate baseEffectiveFrom,
                               BigDecimal locationPrice, LocalDate locationEffectiveFrom, BigDecimal effectivePrice) {
    }

    public record PriceChangedEvent(UUID priceId, UUID variantId, UUID locationId, BigDecimal price, LocalDate effectiveFrom) {
    }

    private static Price map(ResultSet rs, int n) throws SQLException {
        return new Price(Sql.uuid(rs, "id"), Sql.uuid(rs, "variant_id"), Sql.uuid(rs, "location_id"), rs.getBigDecimal("price"),
                Sql.date(rs, "effective_from"), Sql.instant(rs, "created_at"));
    }

    @Transactional(readOnly = true)
    public List<Price> history(UUID variantId) {
        return jdbc.sql("SELECT id, variant_id, location_id, price, effective_from, created_at FROM selling_price WHERE variant_id = :v ORDER BY effective_from DESC, created_at DESC")
                .param("v", Sql.id(variantId)).query(PriceService::map).list();
    }

    @Transactional(readOnly = true)
    public PageResponse<PriceListRow> priceList(UUID locationId, String query, LocalDate on, int page, int size) {
        LocalDate date = on != null ? on : BusinessCalendar.businessDate(clock.instant());
        Map<String, Object> params = new HashMap<>();
        params.put("on", Sql.date(date));
        params.put("location", Sql.id(locationId));
        String where = "v.is_active AND p.is_active";
        if (query != null && !query.isBlank()) {
            where += " AND (v.sku_code LIKE :sku OR p.name LIKE :name)";
            params.put("sku", Sql.prefix(query.toUpperCase(java.util.Locale.ROOT)));
            params.put("name", Sql.contains(query));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM variant v JOIN product p ON p.id = v.product_id WHERE " + where)
                .params(params).query(Long.class).single();
        List<PriceListRow> rows = jdbc.sql("""
                SELECT v.id, v.sku_code, p.name, v.size_code, v.colour_code, v.mrp,
                    (SELECT sp.price FROM selling_price sp WHERE sp.variant_id = v.id AND sp.location_id IS NULL AND sp.effective_from <= :on
                        ORDER BY sp.effective_from DESC, sp.created_at DESC LIMIT 1) AS base_price,
                    (SELECT sp.effective_from FROM selling_price sp WHERE sp.variant_id = v.id AND sp.location_id IS NULL AND sp.effective_from <= :on
                        ORDER BY sp.effective_from DESC, sp.created_at DESC LIMIT 1) AS base_from,
                    (SELECT sp.price FROM selling_price sp WHERE sp.variant_id = v.id AND sp.location_id = :location AND sp.effective_from <= :on
                        ORDER BY sp.effective_from DESC, sp.created_at DESC LIMIT 1) AS location_price,
                    (SELECT sp.effective_from FROM selling_price sp WHERE sp.variant_id = v.id AND sp.location_id = :location AND sp.effective_from <= :on
                        ORDER BY sp.effective_from DESC, sp.created_at DESC LIMIT 1) AS location_from
                FROM variant v JOIN product p ON p.id = v.product_id
                WHERE\s""" + where + " ORDER BY v.sku_code LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> {
                    BigDecimal base = rs.getBigDecimal("base_price");
                    BigDecimal local = rs.getBigDecimal("location_price");
                    return new PriceListRow(Sql.uuid(rs, "id"), rs.getString("sku_code"), rs.getString("name"),
                            emptyToNull(rs.getString("size_code")), emptyToNull(rs.getString("colour_code")), rs.getBigDecimal("mrp"),
                            base, Sql.date(rs, "base_from"), local, Sql.date(rs, "location_from"), local != null ? local : base);
                }).list();
        return PageResponse.of(new PageImpl<>(rows, PageRequest.of(page, size), total), r -> r);
    }

    @Transactional
    public List<Price> set(List<PriceEntry> entries, UUID actor) {
        LocalDate today = BusinessCalendar.businessDate(clock.instant());
        Instant now = clock.instant();
        List<Price> saved = new ArrayList<>();
        String correlationId = CorrelationId.current();
        for (PriceEntry entry : entries) {
            BigDecimal mrp = jdbc.sql("SELECT mrp FROM variant WHERE id = :id").param("id", Sql.id(entry.variantId()))
                    .query((rs, n) -> new Object[] {rs.getBigDecimal(1)}).optional()
                    .map(row -> (BigDecimal) row[0])
                    .orElse(null);
            boolean exists = jdbc.sql("SELECT COUNT(*) FROM variant WHERE id = :id").param("id", Sql.id(entry.variantId())).query(Long.class).single() > 0;
            if (!exists) {
                throw ApiException.unprocessable(VARIANT_NOT_FOUND, "No variant " + entry.variantId());
            }
            if (entry.locationId() != null && jdbc.sql("SELECT COUNT(*) FROM location WHERE id = :id AND parent_location_id IS NULL")
                    .param("id", Sql.id(entry.locationId())).query(Long.class).single() == 0) {
                throw ApiException.unprocessable(LOCATION_NOT_FOUND, "No site location " + entry.locationId());
            }
            if (entry.effectiveFrom().isBefore(today)) {
                throw ApiException.unprocessable(BACKDATED, "A price can start today or later, not on " + entry.effectiveFrom());
            }
            if (mrp != null && entry.price().compareTo(mrp) > 0) {
                throw ApiException.unprocessable(ABOVE_MRP, "The price " + entry.price() + " is above the MRP " + mrp);
            }
            UUID id = UuidV7.generate();
            try {
                jdbc.sql("""
                        INSERT INTO selling_price (id, variant_id, location_id, price, effective_from, created_at, created_by)
                        VALUES (:id, :variant, :location, :price, :from, :now, :actor)
                        """)
                        .param("id", Sql.id(id)).param("variant", Sql.id(entry.variantId())).param("location", Sql.id(entry.locationId()))
                        .param("price", entry.price()).param("from", Sql.date(entry.effectiveFrom()))
                        .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
            } catch (DuplicateKeyException e) {
                throw ApiException.conflict(DUPLICATE, "A price for this variant, location and date is already set");
            }
            Price price = new Price(id, entry.variantId(), entry.locationId(), entry.price(), entry.effectiveFrom(), now);
            saved.add(price);
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("variantId", entry.variantId().toString());
            fields.put("locationId", entry.locationId() == null ? null : entry.locationId().toString());
            fields.put("price", entry.price());
            fields.put("effectiveFrom", entry.effectiveFrom().toString());
            audit.record(AuditEntry.of("selling_price", id, "CREATE", actor, fields, correlationId));
            outbox.append(new OutboxEvent(EVENT_TYPE, 1, "selling_price", id, entry.variantId().toString(),
                    new PriceChangedEvent(id, entry.variantId(), entry.locationId(), entry.price(), entry.effectiveFrom())), correlationId);
        }
        return saved;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
