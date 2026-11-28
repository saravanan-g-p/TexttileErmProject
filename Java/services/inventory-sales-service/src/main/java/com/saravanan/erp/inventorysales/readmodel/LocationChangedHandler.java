package com.saravanan.erp.inventorysales.readmodel;

import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.persistence.Sql;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Keeps {@code rm_location} from {@code org.location.changed.v1}; an older version than the one held is ignored. */
@Component
public class LocationChangedHandler implements EventHandler {

    public record LocationChanged(UUID locationId, String code, String name, String locationType, UUID parentLocationId,
                                  UUID siteLocationId, UUID legalEntityId, String stateCode, boolean stockHolding,
                                  boolean active, int version) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public LocationChangedHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.json = json;
        this.clock = clock;
    }

    @Override
    public String eventType() {
        return "org.location.changed";
    }

    @Override
    public int eventVersion() {
        return 1;
    }

    @Override
    public void handle(EventEnvelope event) {
        LocationChanged l = event.dataAs(json, LocationChanged.class);
        UUID site = l.siteLocationId() != null ? l.siteLocationId() : l.locationId();
        // Insert, or overwrite only when the event is newer than the row (redelivery and replay are no-ops).
        jdbc.sql("""
                INSERT INTO rm_location (id, code, name, location_type, parent_location_id, site_location_id, legal_entity_id,
                    state_code, is_stock_holding, is_active, source_version, updated_at)
                VALUES (:id, :code, :name, :type, :parent, :site, :entity, :state, :stock, :active, :version, :now) AS n
                ON DUPLICATE KEY UPDATE
                    code = IF(n.source_version > rm_location.source_version, n.code, rm_location.code),
                    name = IF(n.source_version > rm_location.source_version, n.name, rm_location.name),
                    location_type = IF(n.source_version > rm_location.source_version, n.location_type, rm_location.location_type),
                    parent_location_id = IF(n.source_version > rm_location.source_version, n.parent_location_id, rm_location.parent_location_id),
                    site_location_id = IF(n.source_version > rm_location.source_version, n.site_location_id, rm_location.site_location_id),
                    legal_entity_id = IF(n.source_version > rm_location.source_version, n.legal_entity_id, rm_location.legal_entity_id),
                    state_code = IF(n.source_version > rm_location.source_version, n.state_code, rm_location.state_code),
                    is_stock_holding = IF(n.source_version > rm_location.source_version, n.is_stock_holding, rm_location.is_stock_holding),
                    is_active = IF(n.source_version > rm_location.source_version, n.is_active, rm_location.is_active),
                    updated_at = IF(n.source_version > rm_location.source_version, n.updated_at, rm_location.updated_at),
                    source_version = GREATEST(n.source_version, rm_location.source_version)
                """)
                .param("id", Sql.id(l.locationId())).param("code", l.code()).param("name", l.name())
                .param("type", l.locationType()).param("parent", Sql.id(l.parentLocationId())).param("site", Sql.id(site))
                .param("entity", Sql.id(l.legalEntityId())).param("state", l.stateCode()).param("stock", l.stockHolding())
                .param("active", l.active()).param("version", l.version()).param("now", Sql.ts(clock.instant()))
                .update();
    }
}
