package com.saravanan.erp.inventorysales.readmodel;

import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Keeps {@code rm_variant} and {@code rm_barcode} from {@code catalog.variant.changed.v1} (decision D7). The
 * variant part (with its barcodes) and the product part are versioned separately: each part is applied only
 * when it is newer than the one held.
 */
@Component
public class VariantChangedHandler implements EventHandler {

    public record VariantPart(UUID id, String sku, String sizeCode, String colourCode, BigDecimal mrp, boolean active,
                              int version, List<String> barcodes) {
    }

    public record ProductPart(UUID id, String code, String name, String itemType, String trackingMode, String stockUom,
                              boolean saleable, boolean active, int version, UUID categoryId, String categoryCode,
                              String brandCode) {
    }

    public record VariantChanged(VariantPart variant, ProductPart product) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public VariantChangedHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.json = json;
        this.clock = clock;
    }

    @Override
    public String eventType() {
        return "catalog.variant.changed";
    }

    @Override
    public int eventVersion() {
        return 1;
    }

    @Override
    public void handle(EventEnvelope event) {
        VariantChanged change = event.dataAs(json, VariantChanged.class);
        VariantPart v = change.variant();
        ProductPart p = change.product();
        byte[] id = Sql.id(v.id());
        var held = jdbc.sql("SELECT variant_version, product_version FROM rm_variant WHERE id = :id FOR UPDATE")
                .param("id", id).query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).optional();
        var now = Sql.ts(clock.instant());
        if (held.isEmpty()) {
            jdbc.sql("""
                    INSERT INTO rm_variant (id, sku, size_code, colour_code, mrp, variant_active, variant_version, product_id,
                        product_code, product_name, item_type, tracking_mode, stock_uom, is_saleable, product_active,
                        product_version, category_id, category_code, brand_code, updated_at)
                    VALUES (:id, :sku, :size, :colour, :mrp, :vactive, :vversion, :pid, :pcode, :pname, :itype, :tracking,
                        :uom, :saleable, :pactive, :pversion, :category, :ccode, :bcode, :now)
                    """)
                    .param("id", id).param("sku", v.sku()).param("size", v.sizeCode()).param("colour", v.colourCode())
                    .param("mrp", v.mrp()).param("vactive", v.active()).param("vversion", v.version())
                    .param("pid", Sql.id(p.id())).param("pcode", p.code()).param("pname", p.name()).param("itype", p.itemType())
                    .param("tracking", p.trackingMode()).param("uom", p.stockUom()).param("saleable", p.saleable())
                    .param("pactive", p.active()).param("pversion", p.version()).param("category", Sql.id(p.categoryId()))
                    .param("ccode", p.categoryCode()).param("bcode", p.brandCode()).param("now", now).update();
            replaceBarcodes(v);
            return;
        }
        if (v.version() > held.get()[0]) {
            jdbc.sql("""
                    UPDATE rm_variant SET sku = :sku, size_code = :size, colour_code = :colour, mrp = :mrp,
                        variant_active = :active, variant_version = :version, updated_at = :now WHERE id = :id
                    """)
                    .param("sku", v.sku()).param("size", v.sizeCode()).param("colour", v.colourCode()).param("mrp", v.mrp())
                    .param("active", v.active()).param("version", v.version()).param("now", now).param("id", id).update();
            replaceBarcodes(v);
        }
        if (p.version() > held.get()[1]) {
            jdbc.sql("""
                    UPDATE rm_variant SET product_code = :code, product_name = :name, item_type = :itype, tracking_mode = :tracking,
                        stock_uom = :uom, is_saleable = :saleable, product_active = :active, product_version = :version,
                        category_id = :category, category_code = :ccode, brand_code = :bcode, updated_at = :now WHERE id = :id
                    """)
                    .param("code", p.code()).param("name", p.name()).param("itype", p.itemType()).param("tracking", p.trackingMode())
                    .param("uom", p.stockUom()).param("saleable", p.saleable()).param("active", p.active())
                    .param("version", p.version()).param("category", Sql.id(p.categoryId())).param("ccode", p.categoryCode())
                    .param("bcode", p.brandCode()).param("now", now).param("id", id).update();
        }
    }

    private void replaceBarcodes(VariantPart v) {
        byte[] id = Sql.id(v.id());
        jdbc.sql("DELETE FROM rm_barcode WHERE variant_id = :id").param("id", id).update();
        for (String code : v.barcodes() == null ? List.<String>of() : v.barcodes()) {
            // A code moved from another variant: the newest event wins.
            jdbc.sql("INSERT INTO rm_barcode (code, variant_id) VALUES (:code, :id) AS n ON DUPLICATE KEY UPDATE variant_id = n.variant_id")
                    .param("code", code).param("id", id).update();
        }
    }
}
