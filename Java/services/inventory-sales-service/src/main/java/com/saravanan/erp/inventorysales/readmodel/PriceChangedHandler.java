package com.saravanan.erp.inventorysales.readmodel;

import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Copies each selling price row from {@code catalog.price.changed.v1}. Price rows never change, so a copy is final. */
@Component
public class PriceChangedHandler implements EventHandler {

    public record PriceChanged(UUID priceId, UUID variantId, UUID locationId, BigDecimal price, LocalDate effectiveFrom) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public PriceChangedHandler(DataSource dataSource, ObjectMapper json) {
        this.jdbc = JdbcClient.create(dataSource);
        this.json = json;
    }

    @Override
    public String eventType() {
        return "catalog.price.changed";
    }

    @Override
    public int eventVersion() {
        return 1;
    }

    @Override
    public void handle(EventEnvelope event) {
        PriceChanged p = event.dataAs(json, PriceChanged.class);
        jdbc.sql("INSERT IGNORE INTO rm_price (id, variant_id, location_id, price, effective_from) VALUES (:id, :variant, :location, :price, :from)")
                .param("id", Sql.id(p.priceId())).param("variant", Sql.id(p.variantId())).param("location", Sql.id(p.locationId()))
                .param("price", p.price()).param("from", Sql.date(p.effectiveFrom())).update();
    }
}
