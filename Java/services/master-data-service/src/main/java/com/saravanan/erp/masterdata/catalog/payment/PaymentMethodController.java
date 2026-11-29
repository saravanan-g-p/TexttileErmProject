package com.saravanan.erp.masterdata.catalog.payment;

import static com.saravanan.erp.platform.security.PermissionCatalog.SETTINGS_MANAGE;

import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Payment methods offered at the POS (seeded CASH, CARD, UPI, CREDIT_NOTE). Changes publish
 * {@code catalog.payment-method.changed.v1}. [PENDING-P5] No terminal integration: the reference is typed.
 */
@RestController
@RequestMapping("/api/master-data/v1/payment-methods")
public class PaymentMethodController {

    public static final String NOT_FOUND = "PAYMENT_METHOD_NOT_FOUND";
    public static final String EVENT_TYPE = "catalog.payment-method.changed";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final OutboxWriter outbox;
    private final Clock clock;

    public PaymentMethodController(DataSource dataSource, AuditWriter audit, OutboxWriter outbox, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record PaymentMethod(UUID id, String code, String name, String kind, boolean requiresReference, int sortOrder,
                                boolean active, int version) {
    }

    public record CreateRequest(@NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{1,19}") String code, @NotBlank @Size(max = 60) String name,
                                @NotNull @Pattern(regexp = "CASH|CARD|UPI|CREDIT_NOTE|OTHER") String kind,
                                @NotNull Boolean requiresReference, @NotNull @Min(0) @Max(999) Integer sortOrder) {
    }

    public record UpdateRequest(@NotBlank @Size(max = 60) String name, @NotNull Boolean requiresReference,
                                @NotNull @Min(0) @Max(999) Integer sortOrder, @NotNull Boolean active) {
    }

    private static PaymentMethod map(ResultSet rs, int n) throws SQLException {
        return new PaymentMethod(Sql.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("kind"),
                rs.getBoolean("requires_reference"), rs.getInt("sort_order"), rs.getBoolean("is_active"), rs.getInt("version"));
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<PaymentMethod> list() {
        return jdbc.sql("SELECT * FROM payment_method ORDER BY sort_order, code").query(PaymentMethodController::map).list();
    }

    @PostMapping
    @Transactional
    @PreAuthorize("hasAuthority('" + SETTINGS_MANAGE + "')")
    public ResponseEntity<PaymentMethod> create(@Valid @RequestBody CreateRequest request) {
        UUID id = UuidV7.generate();
        UUID actor = CurrentActor.id();
        try {
            jdbc.sql("""
                    INSERT INTO payment_method (id, code, name, kind, requires_reference, sort_order, is_active, created_at, created_by, updated_at, updated_by, version)
                    VALUES (:id, :code, :name, :kind, :ref, :sort, TRUE, :now, :actor, :now, :actor, 0)
                    """).param("id", Sql.id(id)).param("code", request.code()).param("name", request.name().strip())
                    .param("kind", request.kind()).param("ref", request.requiresReference()).param("sort", request.sortOrder())
                    .param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor)).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("CODE_TAKEN", "Payment method code already in use: " + request.code());
        }
        PaymentMethod created = find(id);
        record(created, "CREATE", actor);
        return ResponseEntity.status(HttpStatus.CREATED).eTag(EntityTags.of(created.version())).body(created);
    }

    @PutMapping("/{id}")
    @Transactional
    @PreAuthorize("hasAuthority('" + SETTINGS_MANAGE + "')")
    public ResponseEntity<PaymentMethod> update(@PathVariable UUID id, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                @Valid @RequestBody UpdateRequest request) {
        PaymentMethod current = find(id);
        EntityTags.check(ifMatch, current.version());
        UUID actor = CurrentActor.id();
        jdbc.sql("""
                UPDATE payment_method SET name = :name, requires_reference = :ref, sort_order = :sort, is_active = :active,
                    updated_at = :now, updated_by = :actor, version = version + 1 WHERE id = :id AND version = :version
                """).param("name", request.name().strip()).param("ref", request.requiresReference()).param("sort", request.sortOrder())
                .param("active", request.active()).param("now", Sql.ts(clock.instant())).param("actor", Sql.id(actor))
                .param("id", Sql.id(id)).param("version", current.version()).update();
        PaymentMethod after = find(id);
        record(after, "UPDATE", actor);
        return ResponseEntity.ok().eTag(EntityTags.of(after.version())).body(after);
    }

    private PaymentMethod find(UUID id) {
        return jdbc.sql("SELECT * FROM payment_method WHERE id = :id").param("id", Sql.id(id)).query(PaymentMethodController::map)
                .optional().orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No payment method " + id));
    }

    private void record(PaymentMethod method, String action, UUID actor) {
        String correlationId = CorrelationId.current();
        audit.record(AuditEntry.of("payment_method", method.id(), action, actor,
                Map.of("code", method.code(), "name", method.name(), "active", method.active()), correlationId));
        outbox.append(new OutboxEvent(EVENT_TYPE, 1, "payment_method", method.id(), method.id().toString(), method), correlationId);
    }
}
