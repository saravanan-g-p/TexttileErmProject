package com.saravanan.erp.masterdata.partner;

import com.saravanan.erp.masterdata.organisation.location.Address;
import com.saravanan.erp.masterdata.support.Changes;
import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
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
import tools.jackson.databind.ObjectMapper;

/**
 * Vendors (Phase 3, Section 3.2). The code never changes. Each change writes an audit row and a
 * {@code partner.vendor.changed.v1} event with the full state, which purchase-service and finance keep as a
 * read model.
 */
@Service
public class VendorService {

    public static final String NOT_FOUND = "VENDOR_NOT_FOUND";
    public static final String CODE_TAKEN = "CODE_TAKEN";
    public static final String CODE_IMMUTABLE = "CODE_IMMUTABLE";
    public static final String EVENT_TYPE = "partner.vendor.changed";

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public VendorService(DataSource dataSource, ObjectMapper json, AuditWriter audit, OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.json = json;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record VendorDetails(String name, String contactPerson, String phone, String email, String gstin, String pan,
                                String stateCode, Address address, int paymentTermsDays) {
    }

    public record Vendor(UUID id, String code, String name, String contactPerson, String phone, String email,
                         String gstin, String pan, String stateCode, Address address, int paymentTermsDays,
                         boolean active, Instant createdAt, Instant updatedAt, int version) {

        Map<String, Object> snapshot() {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("code", code);
            fields.put("name", name);
            fields.put("contactPerson", contactPerson);
            fields.put("gstin", gstin);
            fields.put("pan", pan);
            fields.put("stateCode", stateCode);
            fields.put("address", address);
            fields.put("paymentTermsDays", paymentTermsDays);
            fields.put("active", active);
            return fields;
        }
    }

    /** Event payload: everything except contact details, which stay in master data. */
    public record VendorChangedEvent(UUID vendorId, String code, String name, String gstin, String stateCode,
                                     Address address, int paymentTermsDays, boolean active, int version) {
    }

    private static final String COLUMNS = """
            id, code, name, contact_person, phone, email, gstin, pan, state_code, CAST(address AS CHAR) AS address,
            payment_terms_days, is_active, created_at, updated_at, version
            """;

    private Vendor map(ResultSet rs, int n) throws SQLException {
        return new Vendor(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("contact_person"),
                rs.getString("phone"), rs.getString("email"), rs.getString("gstin"), rs.getString("pan"), rs.getString("state_code"),
                json.readValue(rs.getString("address"), Address.class), rs.getInt("payment_terms_days"), rs.getBoolean("is_active"),
                Sql.instant(rs, "created_at"), Sql.instant(rs, "updated_at"), rs.getInt("version"));
    }

    @Transactional(readOnly = true)
    public PageResponse<Vendor> search(String query, Boolean active, int page, int size) {
        StringBuilder where = new StringBuilder("TRUE");
        Map<String, Object> params = new HashMap<>();
        if (query != null && !query.isBlank()) {
            where.append(" AND (code LIKE :code OR name LIKE :name)");
            params.put("code", Sql.prefix(query.toUpperCase(java.util.Locale.ROOT)));
            params.put("name", Sql.contains(query));
        }
        if (active != null) {
            where.append(" AND is_active = :active");
            params.put("active", active);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM vendor WHERE " + where).params(params).query(Long.class).single();
        List<Vendor> items = jdbc.sql("SELECT " + COLUMNS + " FROM vendor WHERE " + where + " ORDER BY name, code LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long) page * size).query(this::map).list();
        return PageResponse.of(new PageImpl<>(items, PageRequest.of(page, size), total), v -> v);
    }

    @Transactional(readOnly = true)
    public Vendor get(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM vendor WHERE id = :id").param("id", Sql.id(id)).query(this::map)
                .optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No vendor " + id));
    }

    @Transactional
    public Vendor create(String code, VendorDetails details, UUID actor) {
        Instant now = clock.instant();
        UUID id = UuidV7.generate();
        try {
            jdbc.sql("""
                    INSERT INTO vendor (id, code, name, contact_person, phone, email, gstin, pan, state_code, address,
                        payment_terms_days, is_active, created_at, created_by, updated_at, updated_by, version)
                    VALUES (:id, :code, :name, :contact, :phone, :email, :gstin, :pan, :state, CAST(:address AS JSON),
                        :terms, TRUE, :now, :actor, :now, :actor, 0)
                    """)
                    .params(columns(details)).param("id", Sql.id(id)).param("code", code)
                    .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict(CODE_TAKEN, "Vendor code already in use: " + code);
        }
        Vendor vendor = get(id);
        record(vendor, "CREATE", vendor.snapshot(), actor);
        return vendor;
    }

    @Transactional
    public Vendor update(UUID id, String ifMatch, String code, VendorDetails details, UUID actor) {
        Vendor current = get(id);
        EntityTags.check(ifMatch, current.version());
        if (!current.code().equals(code)) {
            throw ApiException.conflict(CODE_IMMUTABLE, "A vendor's code cannot change");
        }
        int updated = jdbc.sql("""
                UPDATE vendor SET name = :name, contact_person = :contact, phone = :phone, email = :email, gstin = :gstin,
                    pan = :pan, state_code = :state, address = CAST(:address AS JSON), payment_terms_days = :terms,
                    updated_at = :now, updated_by = :actor, version = version + 1
                WHERE id = :id AND version = :version
                """)
                .params(columns(details)).param("id", Sql.id(id)).param("version", current.version())
                .param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).update();
        if (updated != 1) {
            throw EntityTags.staleVersion();
        }
        Vendor after = get(id);
        Map<String, Object> changes = Changes.between(current.snapshot(), after.snapshot());
        if (!changes.isEmpty()) {
            record(after, "UPDATE", changes, actor);
        }
        return after;
    }

    @Transactional
    public Vendor setActive(UUID id, String ifMatch, boolean active, UUID actor) {
        Vendor current = get(id);
        EntityTags.check(ifMatch, current.version());
        if (current.active() == active) {
            return current;
        }
        jdbc.sql("UPDATE vendor SET is_active = :active, updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id AND version = :version")
                .param("active", active).param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor))
                .param("id", Sql.id(id)).param("version", current.version()).update();
        Vendor after = get(id);
        record(after, active ? "ACTIVATE" : "DEACTIVATE", Map.of("active", active), actor);
        return after;
    }

    private Map<String, Object> columns(VendorDetails details) {
        Map<String, Object> params = new HashMap<>();
        params.put("name", details.name());
        params.put("contact", details.contactPerson());
        params.put("phone", details.phone());
        params.put("email", details.email());
        params.put("gstin", details.gstin());
        params.put("pan", details.pan());
        params.put("state", details.stateCode());
        params.put("address", json.writeValueAsString(details.address()));
        params.put("terms", details.paymentTermsDays());
        return params;
    }

    private void record(Vendor vendor, String action, Map<String, Object> changes, UUID actor) {
        String correlationId = CorrelationId.current();
        audit.record(AuditEntry.of("vendor", vendor.id(), action, actor, changes, correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "vendor", vendor.id(), vendor.id().toString(),
                new VendorChangedEvent(vendor.id(), vendor.code(), vendor.name(), vendor.gstin(), vendor.stateCode(),
                        vendor.address(), vendor.paymentTermsDays(), vendor.active(), vendor.version())), correlationId);
    }
}
