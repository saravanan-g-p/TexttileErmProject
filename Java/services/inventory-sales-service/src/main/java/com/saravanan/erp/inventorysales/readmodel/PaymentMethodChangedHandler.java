package com.saravanan.erp.inventorysales.readmodel;

import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.persistence.Sql;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Keeps {@code rm_payment_method} from {@code catalog.payment-method.changed.v1}, newest version wins. */
@Component
public class PaymentMethodChangedHandler implements EventHandler {

    public record PaymentMethodChanged(UUID id, String code, String name, String kind, boolean requiresReference,
                                       int sortOrder, boolean active, int version) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public PaymentMethodChangedHandler(DataSource dataSource, ObjectMapper json) {
        this.jdbc = JdbcClient.create(dataSource);
        this.json = json;
    }

    @Override
    public String eventType() {
        return "catalog.payment-method.changed";
    }

    @Override
    public int eventVersion() {
        return 1;
    }

    @Override
    public void handle(EventEnvelope event) {
        PaymentMethodChanged m = event.dataAs(json, PaymentMethodChanged.class);
        jdbc.sql("""
                INSERT INTO rm_payment_method (id, code, name, kind, requires_reference, sort_order, is_active, source_version)
                VALUES (:id, :code, :name, :kind, :ref, :sort, :active, :version) AS n
                ON DUPLICATE KEY UPDATE
                    name = IF(n.source_version > rm_payment_method.source_version, n.name, rm_payment_method.name),
                    requires_reference = IF(n.source_version > rm_payment_method.source_version, n.requires_reference, rm_payment_method.requires_reference),
                    sort_order = IF(n.source_version > rm_payment_method.source_version, n.sort_order, rm_payment_method.sort_order),
                    is_active = IF(n.source_version > rm_payment_method.source_version, n.is_active, rm_payment_method.is_active),
                    source_version = GREATEST(n.source_version, rm_payment_method.source_version)
                """)
                .param("id", Sql.id(m.id())).param("code", m.code()).param("name", m.name()).param("kind", m.kind())
                .param("ref", m.requiresReference()).param("sort", m.sortOrder()).param("active", m.active())
                .param("version", m.version()).update();
    }
}
