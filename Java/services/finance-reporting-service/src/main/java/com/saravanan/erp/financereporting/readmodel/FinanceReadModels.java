package com.saravanan.erp.financereporting.readmodel;

import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lookups on the vendor and location copies. */
@Component
public class FinanceReadModels {

    public static final String VENDOR_NOT_FOUND = "VENDOR_NOT_FOUND";
    public static final String VENDOR_INACTIVE = "VENDOR_INACTIVE";
    public static final String LOCATION_NOT_FOUND = "LOCATION_NOT_FOUND";

    public record Vendor(UUID id, String code, String name, int paymentTermsDays, boolean active) {
    }

    public record Location(UUID id, String code, String name, boolean active) {
    }

    private final JdbcClient jdbc;

    public FinanceReadModels(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public Vendor vendor(UUID id) {
        return jdbc.sql("SELECT id, code, name, payment_terms_days, is_active FROM rm_vendor WHERE id = :id").param("id", Sql.id(id))
                .query((rs, n) -> new Vendor(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getInt("payment_terms_days"),
                        rs.getBoolean("is_active")))
                .optional().orElseThrow(() -> ApiException.notFound(VENDOR_NOT_FOUND, "No vendor " + id));
    }

    public Vendor activeVendor(UUID id) {
        Vendor vendor = vendor(id);
        if (!vendor.active()) {
            throw ApiException.unprocessable(VENDOR_INACTIVE, "Vendor " + vendor.code() + " is inactive");
        }
        return vendor;
    }

    public Location location(UUID id) {
        return jdbc.sql("SELECT id, code, name, is_active FROM rm_location WHERE id = :id").param("id", Sql.id(id))
                .query((rs, n) -> new Location(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getBoolean("is_active")))
                .optional().orElseThrow(() -> ApiException.unprocessable(LOCATION_NOT_FOUND, "No location " + id));
    }

    /** The location code for a voucher or export line, or the id when the location copy has not arrived yet. */
    public String locationCode(UUID id) {
        return jdbc.sql("SELECT code FROM rm_location WHERE id = :id").param("id", Sql.id(id)).query(String.class).optional()
                .orElse(id.toString());
    }
}
