package com.saravanan.erp.financereporting.readmodel;

import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.persistence.Sql;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * The master-data copies finance keeps (A7): vendors and locations. Each event carries the full state and its
 * version; an older version than the one held is ignored, so redelivery and replay are safe.
 */
@Configuration
public class FinanceReadModelHandlers {

    public record VendorChanged(UUID vendorId, String code, String name, String gstin, int paymentTermsDays, boolean active, int version) {
    }

    public record LocationChanged(UUID locationId, String code, String name, String locationType, UUID siteLocationId, boolean active,
                                  int version) {
    }

    private static final String NEWER = "n.source_version > %1$s.source_version";

    @Bean
    EventHandler financeVendorHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("partner.vendor.changed", "FinanceVendorHandler", event -> {
            VendorChanged v = event.dataAs(json, VendorChanged.class);
            jdbc.sql("""
                    INSERT INTO rm_vendor (id, code, name, gstin, payment_terms_days, is_active, source_version, updated_at)
                    VALUES (:id, :code, :name, :gstin, :terms, :active, :version, :now) AS n
                    ON DUPLICATE KEY UPDATE
                        name = IF(%1$s, n.name, rm_vendor.name), gstin = IF(%1$s, n.gstin, rm_vendor.gstin),
                        payment_terms_days = IF(%1$s, n.payment_terms_days, rm_vendor.payment_terms_days),
                        is_active = IF(%1$s, n.is_active, rm_vendor.is_active), updated_at = IF(%1$s, n.updated_at, rm_vendor.updated_at),
                        source_version = GREATEST(n.source_version, rm_vendor.source_version)
                    """.formatted(NEWER.formatted("rm_vendor")))
                    .param("id", Sql.id(v.vendorId())).param("code", v.code()).param("name", v.name()).param("gstin", v.gstin())
                    .param("terms", v.paymentTermsDays()).param("active", v.active()).param("version", v.version())
                    .param("now", Sql.ts(clock.instant())).update();
        });
    }

    @Bean
    EventHandler financeLocationHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("org.location.changed", "FinanceLocationHandler", event -> {
            LocationChanged l = event.dataAs(json, LocationChanged.class);
            jdbc.sql("""
                    INSERT INTO rm_location (id, code, name, location_type, site_location_id, is_active, source_version, updated_at)
                    VALUES (:id, :code, :name, :type, :site, :active, :version, :now) AS n
                    ON DUPLICATE KEY UPDATE
                        code = IF(%1$s, n.code, rm_location.code), name = IF(%1$s, n.name, rm_location.name),
                        location_type = IF(%1$s, n.location_type, rm_location.location_type),
                        is_active = IF(%1$s, n.is_active, rm_location.is_active), updated_at = IF(%1$s, n.updated_at, rm_location.updated_at),
                        source_version = GREATEST(n.source_version, rm_location.source_version)
                    """.formatted(NEWER.formatted("rm_location")))
                    .param("id", Sql.id(l.locationId())).param("code", l.code()).param("name", l.name()).param("type", l.locationType())
                    .param("site", Sql.id(l.siteLocationId() != null ? l.siteLocationId() : l.locationId()))
                    .param("active", l.active()).param("version", l.version()).param("now", Sql.ts(clock.instant())).update();
        });
    }

    /** Wraps a lambda as a version 1 handler. Shared by the finance consumers. */
    public static EventHandler handler(String type, String consumer, Consumer<EventEnvelope> apply) {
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
