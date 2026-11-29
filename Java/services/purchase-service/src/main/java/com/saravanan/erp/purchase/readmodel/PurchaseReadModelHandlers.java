package com.saravanan.erp.purchase.readmodel;

import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * The master-data copies purchasing keeps (A7): vendors, locations and variants. Each event carries the full
 * state and its version; an older version than the one held is ignored, so redelivery and replay are safe.
 */
@Configuration
public class PurchaseReadModelHandlers {

    public record VendorChanged(UUID vendorId, String code, String name, String gstin, String stateCode, int paymentTermsDays,
                                boolean active, int version) {
    }

    public record LocationChanged(UUID locationId, String code, String name, String locationType, UUID parentLocationId,
                                  UUID siteLocationId, boolean stockHolding, boolean active, int version) {
    }

    public record VariantPart(UUID id, String sku, String sizeCode, String colourCode, BigDecimal mrp, boolean active, int version) {
    }

    public record ProductPart(UUID id, String code, String name, String trackingMode, String stockUom, boolean purchasable,
                              boolean active, int version) {
    }

    public record VariantChanged(VariantPart variant, ProductPart product) {
    }

    private static final String NEWER = "n.source_version > %1$s.source_version";

    @Bean
    EventHandler purchaseVendorHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("partner.vendor.changed", "PurchaseVendorHandler", event -> {
            VendorChanged v = event.dataAs(json, VendorChanged.class);
            String newer = NEWER.formatted("rm_vendor");
            jdbc.sql("""
                    INSERT INTO rm_vendor (id, code, name, state_code, gstin, payment_terms_days, is_active, source_version, updated_at)
                    VALUES (:id, :code, :name, :state, :gstin, :terms, :active, :version, :now) AS n
                    ON DUPLICATE KEY UPDATE
                        name = IF(%1$s, n.name, rm_vendor.name), state_code = IF(%1$s, n.state_code, rm_vendor.state_code),
                        gstin = IF(%1$s, n.gstin, rm_vendor.gstin),
                        payment_terms_days = IF(%1$s, n.payment_terms_days, rm_vendor.payment_terms_days),
                        is_active = IF(%1$s, n.is_active, rm_vendor.is_active), updated_at = IF(%1$s, n.updated_at, rm_vendor.updated_at),
                        source_version = GREATEST(n.source_version, rm_vendor.source_version)
                    """.formatted(newer))
                    .param("id", Sql.id(v.vendorId())).param("code", v.code()).param("name", v.name()).param("state", v.stateCode())
                    .param("gstin", v.gstin()).param("terms", v.paymentTermsDays()).param("active", v.active())
                    .param("version", v.version()).param("now", Sql.ts(clock.instant())).update();
        });
    }

    @Bean
    EventHandler purchaseLocationHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("org.location.changed", "PurchaseLocationHandler", event -> {
            LocationChanged l = event.dataAs(json, LocationChanged.class);
            String newer = NEWER.formatted("rm_location");
            jdbc.sql("""
                    INSERT INTO rm_location (id, code, name, location_type, parent_location_id, site_location_id, is_stock_holding,
                        is_active, source_version, updated_at)
                    VALUES (:id, :code, :name, :type, :parent, :site, :stock, :active, :version, :now) AS n
                    ON DUPLICATE KEY UPDATE
                        code = IF(%1$s, n.code, rm_location.code), name = IF(%1$s, n.name, rm_location.name),
                        location_type = IF(%1$s, n.location_type, rm_location.location_type),
                        is_stock_holding = IF(%1$s, n.is_stock_holding, rm_location.is_stock_holding),
                        is_active = IF(%1$s, n.is_active, rm_location.is_active), updated_at = IF(%1$s, n.updated_at, rm_location.updated_at),
                        source_version = GREATEST(n.source_version, rm_location.source_version)
                    """.formatted(newer))
                    .param("id", Sql.id(l.locationId())).param("code", l.code()).param("name", l.name()).param("type", l.locationType())
                    .param("parent", Sql.id(l.parentLocationId()))
                    .param("site", Sql.id(l.siteLocationId() != null ? l.siteLocationId() : l.locationId()))
                    .param("stock", l.stockHolding()).param("active", l.active()).param("version", l.version())
                    .param("now", Sql.ts(clock.instant())).update();
        });
    }

    @Bean
    EventHandler purchaseVariantHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("catalog.variant.changed", "PurchaseVariantHandler", event -> {
            VariantChanged change = event.dataAs(json, VariantChanged.class);
            VariantPart v = change.variant();
            ProductPart p = change.product();
            jdbc.sql("""
                    INSERT INTO rm_variant (id, sku, size_code, colour_code, mrp, variant_active, variant_version, product_id, product_code,
                        product_name, tracking_mode, stock_uom, is_purchasable, product_active, product_version, updated_at)
                    VALUES (:id, :sku, :size, :colour, :mrp, :vactive, :vversion, :pid, :pcode, :pname, :tracking, :uom, :purchasable,
                        :pactive, :pversion, :now) AS n
                    ON DUPLICATE KEY UPDATE
                        sku = IF(n.variant_version > rm_variant.variant_version, n.sku, rm_variant.sku),
                        size_code = IF(n.variant_version > rm_variant.variant_version, n.size_code, rm_variant.size_code),
                        colour_code = IF(n.variant_version > rm_variant.variant_version, n.colour_code, rm_variant.colour_code),
                        mrp = IF(n.variant_version > rm_variant.variant_version, n.mrp, rm_variant.mrp),
                        variant_active = IF(n.variant_version > rm_variant.variant_version, n.variant_active, rm_variant.variant_active),
                        product_code = IF(n.product_version > rm_variant.product_version, n.product_code, rm_variant.product_code),
                        product_name = IF(n.product_version > rm_variant.product_version, n.product_name, rm_variant.product_name),
                        tracking_mode = IF(n.product_version > rm_variant.product_version, n.tracking_mode, rm_variant.tracking_mode),
                        stock_uom = IF(n.product_version > rm_variant.product_version, n.stock_uom, rm_variant.stock_uom),
                        is_purchasable = IF(n.product_version > rm_variant.product_version, n.is_purchasable, rm_variant.is_purchasable),
                        product_active = IF(n.product_version > rm_variant.product_version, n.product_active, rm_variant.product_active),
                        updated_at = n.updated_at,
                        variant_version = GREATEST(n.variant_version, rm_variant.variant_version),
                        product_version = GREATEST(n.product_version, rm_variant.product_version)
                    """)
                    .param("id", Sql.id(v.id())).param("sku", v.sku()).param("size", v.sizeCode()).param("colour", v.colourCode())
                    .param("mrp", v.mrp()).param("vactive", v.active()).param("vversion", v.version()).param("pid", Sql.id(p.id()))
                    .param("pcode", p.code()).param("pname", p.name()).param("tracking", p.trackingMode()).param("uom", p.stockUom())
                    .param("purchasable", p.purchasable()).param("pactive", p.active()).param("pversion", p.version())
                    .param("now", Sql.ts(clock.instant())).update();
        });
    }

    private static EventHandler handler(String type, String consumer, java.util.function.Consumer<EventEnvelope> apply) {
        return new EventHandler() {
            @Override
            public String eventType() {
                return type;
            }

            @Override
            public int eventVersion() {
                return 1;
            }

            @Override
            public void handle(EventEnvelope event) {
                apply.accept(event);
            }

            @Override
            public String consumerName() {
                return consumer;
            }
        };
    }
}
