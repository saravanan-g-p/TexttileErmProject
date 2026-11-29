package com.saravanan.erp.purchase.readmodel;

import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lookups over the vendor, location and variant copies. */
@Component
public class PurchaseReadModels {

    public static final String VENDOR_NOT_FOUND = "VENDOR_NOT_FOUND";
    public static final String VENDOR_INACTIVE = "VENDOR_INACTIVE";
    public static final String LOCATION_NOT_FOUND = "LOCATION_NOT_FOUND";
    public static final String VARIANT_NOT_FOUND = "VARIANT_NOT_FOUND";
    public static final String VARIANT_NOT_PURCHASABLE = "VARIANT_NOT_PURCHASABLE";

    public record Vendor(UUID id, String code, String name, String stateCode, String gstin, int paymentTermsDays, boolean active) {
    }

    public record Location(UUID id, String code, String name, String type, UUID siteId, boolean stockHolding, boolean active) {
    }

    public record Variant(UUID id, String sku, String productName, String sizeCode, String colourCode, String trackingMode,
                          String stockUom, boolean purchasable, boolean active) {

        public boolean tracked() {
            return !"NONE".equals(trackingMode);
        }
    }

    private final JdbcClient jdbc;

    public PurchaseReadModels(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public Vendor vendor(UUID id) {
        return jdbc.sql("SELECT * FROM rm_vendor WHERE id = :id").param("id", Sql.id(id))
                .query((rs, n) -> new Vendor(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("state_code"),
                        rs.getString("gstin"), rs.getInt("payment_terms_days"), rs.getBoolean("is_active")))
                .optional().orElseThrow(() -> ApiException.unprocessable(VENDOR_NOT_FOUND, "No vendor " + id));
    }

    public Vendor activeVendor(UUID id) {
        Vendor vendor = vendor(id);
        if (!vendor.active()) {
            throw ApiException.unprocessable(VENDOR_INACTIVE, "Vendor " + vendor.code() + " is inactive");
        }
        return vendor;
    }

    /** An active stock-holding site (not a sub-location): goods are ordered and received at sites. */
    public Location site(UUID id) {
        Location location = jdbc.sql("SELECT * FROM rm_location WHERE id = :id").param("id", Sql.id(id))
                .query((rs, n) -> new Location(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"),
                        rs.getString("location_type"), Sql.uuid(rs, "site_location_id"), rs.getBoolean("is_stock_holding"),
                        rs.getBoolean("is_active")))
                .optional().orElseThrow(() -> ApiException.unprocessable(LOCATION_NOT_FOUND, "No location " + id));
        if (!location.id().equals(location.siteId()) || !location.stockHolding() || !location.active()) {
            throw ApiException.unprocessable(LOCATION_NOT_FOUND, "Location " + location.code() + " is not an active stock-holding site");
        }
        return location;
    }

    public Variant variant(UUID id) {
        return jdbc.sql("SELECT * FROM rm_variant WHERE id = :id").param("id", Sql.id(id))
                .query((rs, n) -> new Variant(Sql.uuid(rs, "id"), rs.getString("sku"), rs.getString("product_name"),
                        rs.getString("size_code"), rs.getString("colour_code"), rs.getString("tracking_mode"), rs.getString("stock_uom"),
                        rs.getBoolean("is_purchasable"), rs.getBoolean("variant_active") && rs.getBoolean("product_active")))
                .optional().orElseThrow(() -> ApiException.unprocessable(VARIANT_NOT_FOUND, "No variant " + id));
    }

    public Variant purchasableVariant(UUID id) {
        Variant variant = variant(id);
        if (!variant.active() || !variant.purchasable()) {
            throw ApiException.unprocessable(VARIANT_NOT_PURCHASABLE, variant.sku() + " is inactive or not purchasable");
        }
        return variant;
    }
}
