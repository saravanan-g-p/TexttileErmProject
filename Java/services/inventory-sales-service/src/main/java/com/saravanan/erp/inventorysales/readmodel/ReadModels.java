package com.saravanan.erp.inventorysales.readmodel;

import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lookups over the master-data copies this service keeps. Never a call to another service (A7). */
@Component
public class ReadModels {

    public static final String LOCATION_NOT_FOUND = "LOCATION_NOT_FOUND";
    public static final String LOCATION_NOT_STOCK_HOLDING = "LOCATION_NOT_STOCK_HOLDING";
    public static final String VARIANT_NOT_FOUND = "VARIANT_NOT_FOUND";
    public static final String VARIANT_INACTIVE = "VARIANT_INACTIVE";

    public record Location(UUID id, String code, String name, String type, UUID parentId, UUID siteId, UUID legalEntityId,
                           String stateCode, boolean stockHolding, boolean active) {

        public boolean isSite() {
            return parentId == null;
        }
    }

    public record Variant(UUID id, String sku, String sizeCode, String colourCode, BigDecimal mrp, UUID productId,
                          String productCode, String productName, String itemType, String trackingMode, String stockUom,
                          boolean saleable, boolean active, UUID categoryId, String categoryCode, String brandCode) {

        /** Rolls, pieces and lots carry a stock unit with its own label; NONE is counted by quantity only. */
        public boolean tracked() {
            return !"NONE".equals(trackingMode);
        }

        public String description() {
            StringBuilder text = new StringBuilder(productName);
            if (colourCode != null) {
                text.append(' ').append(colourCode);
            }
            if (sizeCode != null) {
                text.append(' ').append(sizeCode);
            }
            return text.toString();
        }
    }

    private final JdbcClient jdbc;

    public ReadModels(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    private static Location location(ResultSet rs, int n) throws SQLException {
        return new Location(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("location_type"),
                Sql.uuid(rs, "parent_location_id"), Sql.uuid(rs, "site_location_id"), Sql.uuid(rs, "legal_entity_id"),
                rs.getString("state_code"), rs.getBoolean("is_stock_holding"), rs.getBoolean("is_active"));
    }

    static Variant variant(ResultSet rs, int n) throws SQLException {
        return new Variant(Sql.uuid(rs, "id"), rs.getString("sku"), rs.getString("size_code"), rs.getString("colour_code"),
                rs.getBigDecimal("mrp"), Sql.uuid(rs, "product_id"), rs.getString("product_code"), rs.getString("product_name"),
                rs.getString("item_type"), rs.getString("tracking_mode"), rs.getString("stock_uom"), rs.getBoolean("is_saleable"),
                rs.getBoolean("variant_active") && rs.getBoolean("product_active"), Sql.uuid(rs, "category_id"),
                rs.getString("category_code"), rs.getString("brand_code"));
    }

    public Optional<Location> findLocation(UUID id) {
        return jdbc.sql("SELECT * FROM rm_location WHERE id = :id").param("id", Sql.id(id)).query(ReadModels::location).optional();
    }

    public Location location(UUID id) {
        return findLocation(id).orElseThrow(() -> ApiException.unprocessable(LOCATION_NOT_FOUND, "No location " + id));
    }

    /** An active stock-holding location, or 422. */
    public Location stockLocation(UUID id) {
        Location location = location(id);
        if (!location.active() || !location.stockHolding()) {
            throw ApiException.unprocessable(LOCATION_NOT_STOCK_HOLDING, "Location " + location.code() + " does not hold stock");
        }
        return location;
    }

    /** The site's active sub-location of a type (IN_TRANSIT, QUARANTINE or DAMAGED), created with the site (H5). */
    public Location subLocation(UUID siteId, String type) {
        return jdbc.sql("SELECT * FROM rm_location WHERE site_location_id = :site AND location_type = :type AND is_active")
                .param("site", Sql.id(siteId)).param("type", type).query(ReadModels::location).optional()
                .orElseThrow(() -> ApiException.unprocessable(LOCATION_NOT_FOUND, "The site has no active " + type + " location"));
    }

    public Optional<Variant> findVariant(UUID id) {
        return jdbc.sql("SELECT * FROM rm_variant WHERE id = :id").param("id", Sql.id(id)).query(ReadModels::variant).optional();
    }

    public Variant variant(UUID id) {
        return findVariant(id).orElseThrow(() -> ApiException.unprocessable(VARIANT_NOT_FOUND, "No variant " + id));
    }

    public Variant activeVariant(UUID id) {
        Variant variant = variant(id);
        if (!variant.active()) {
            throw ApiException.unprocessable(VARIANT_INACTIVE, "Variant " + variant.sku() + " is inactive");
        }
        return variant;
    }

    /** The variant a variant barcode or vendor code belongs to. */
    public Optional<Variant> variantByBarcode(String code) {
        return jdbc.sql("SELECT v.* FROM rm_barcode b JOIN rm_variant v ON v.id = b.variant_id WHERE b.code = :code")
                .param("code", code).query(ReadModels::variant).optional();
    }

    /** The selling price on a date: a site price wins over the all-locations price. Null when none is set. */
    public BigDecimal price(UUID variantId, UUID siteId, LocalDate on) {
        return jdbc.sql("""
                SELECT price FROM rm_price WHERE variant_id = :variant AND effective_from <= :on
                    AND (location_id = :site OR location_id IS NULL)
                ORDER BY (location_id IS NULL), effective_from DESC LIMIT 1
                """)
                .param("variant", Sql.id(variantId)).param("site", Sql.id(siteId)).param("on", Sql.date(on))
                .query(BigDecimal.class).optional().orElse(null);
    }
}
