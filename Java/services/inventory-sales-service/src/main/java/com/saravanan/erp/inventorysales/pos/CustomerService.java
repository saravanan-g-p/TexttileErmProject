package com.saravanan.erp.inventorysales.pos;

import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import com.saravanan.erp.platform.web.PageResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Walk-in customers, found by phone at the counter (Phase 3 decision: customers are owned by inventory-sales). */
@Service
public class CustomerService {

    public static final String NOT_FOUND = "CUSTOMER_NOT_FOUND";
    public static final String PHONE_TAKEN = "CUSTOMER_PHONE_TAKEN";

    public record Customer(UUID id, String phone, String name, String email, String city, String notes, boolean active, Instant createdAt,
                           int version) {
    }

    public record CustomerInput(String phone, String name, String email, String city, String notes, Boolean active) {
    }

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final Clock clock;

    public CustomerService(DataSource dataSource, AuditWriter audit, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.audit = audit;
        this.clock = clock;
    }

    private static Customer map(ResultSet rs, int n) throws SQLException {
        return new Customer(Sql.uuid(rs, "id"), rs.getString("phone"), rs.getString("name"), rs.getString("email"), rs.getString("city"),
                rs.getString("notes"), rs.getBoolean("is_active"), Sql.instant(rs, "created_at"), rs.getInt("version"));
    }

    @Transactional
    public Customer create(CustomerInput input, UUID actor) {
        UUID id = UuidV7.generate();
        Instant now = clock.instant();
        try {
            jdbc.sql("""
                    INSERT INTO customer (id, phone, name, email, city, notes, is_active, created_at, created_by, updated_at, updated_by, version)
                    VALUES (:id, :phone, :name, :email, :city, :notes, TRUE, :now, :actor, :now, :actor, 0)
                    """).param("id", Sql.id(id)).param("phone", input.phone()).param("name", input.name().strip())
                    .param("email", blank(input.email())).param("city", blank(input.city())).param("notes", blank(input.notes()))
                    .param("now", Sql.ts(now)).param("actor", Sql.id(actor)).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict(PHONE_TAKEN, "A customer with this phone number already exists");
        }
        audit.record(AuditEntry.of("customer", id, "CREATE", actor, Map.of("name", input.name().strip()), CorrelationId.current()));
        return get(id);
    }

    @Transactional
    public Customer update(UUID id, String ifMatch, CustomerInput input, UUID actor) {
        Customer current = get(id);
        EntityTags.check(ifMatch, current.version());
        try {
            int changed = jdbc.sql("""
                    UPDATE customer SET phone = :phone, name = :name, email = :email, city = :city, notes = :notes, is_active = :active,
                        updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id AND version = :version
                    """).param("phone", input.phone()).param("name", input.name().strip()).param("email", blank(input.email()))
                    .param("city", blank(input.city())).param("notes", blank(input.notes()))
                    .param("active", input.active() == null ? current.active() : input.active()).param("now", Sql.ts(clock.instant()))
                    .param("actor", Sql.id(actor)).param("id", Sql.id(id)).param("version", current.version()).update();
            if (changed == 0) {
                throw EntityTags.staleVersion();
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict(PHONE_TAKEN, "A customer with this phone number already exists");
        }
        audit.record(AuditEntry.of("customer", id, "UPDATE", actor, Map.of("name", input.name().strip()), CorrelationId.current()));
        return get(id);
    }

    @Transactional(readOnly = true)
    public Customer get(UUID id) {
        return jdbc.sql("SELECT * FROM customer WHERE id = :id").param("id", Sql.id(id)).query(CustomerService::map).optional()
                .orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No customer " + id));
    }

    @Transactional(readOnly = true)
    public PageResult<Customer> search(String query, int page, int size) {
        String where = " WHERE 1 = 1";
        Map<String, Object> params = new HashMap<>();
        if (query != null && !query.isBlank()) {
            where += " AND (phone LIKE :phone OR name LIKE :name)";
            params.put("phone", Sql.prefix(query));
            params.put("name", Sql.contains(query));
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM customer" + where).params(params).query(Long.class).single();
        List<Customer> rows = jdbc.sql("SELECT * FROM customer" + where + " ORDER BY name LIMIT :limit OFFSET :offset").params(params)
                .param("limit", size).param("offset", (long) page * size).query(CustomerService::map).list();
        return PageResult.of(rows, page, size, total);
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
