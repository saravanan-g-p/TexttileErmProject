package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.masterdata.access.AccessDtos.RoleResponse;
import com.saravanan.erp.masterdata.access.AccessStore.RoleRow;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Roles and their permissions. The administrator (super) role is fixed. */
@Service
public class RoleService {

    public static final String NOT_FOUND = "ROLE_NOT_FOUND";
    public static final String CODE_TAKEN = "CODE_TAKEN";
    public static final String UNKNOWN_PERMISSION = "UNKNOWN_PERMISSION";
    public static final String SYSTEM_ROLE = "SYSTEM_ROLE_READ_ONLY";

    private final AccessStore store;
    private final AuditWriter audit;
    private final Clock clock;

    public RoleService(AccessStore store, AuditWriter audit, Clock clock) {
        this.store = store;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RoleResponse> list() {
        return store.roles().stream().map(this::response).toList();
    }

    @Transactional(readOnly = true)
    public RoleResponse get(UUID id) {
        return response(find(id));
    }

    @Transactional
    public RoleResponse create(String code, String name, String description, List<String> permissions, UUID actor) {
        requireKnown(permissions);
        if (store.roleCodeExists(code)) {
            throw ApiException.conflict(CODE_TAKEN, "Role code already in use: " + code);
        }
        UUID id = UuidV7.generate();
        try {
            store.insertRole(id, code, name.strip(), blankToNull(description), actor, clock.instant());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict(CODE_TAKEN, "Role code already in use: " + code);
        }
        store.replaceRolePermissions(id, permissions);
        audit.record(AuditEntry.of("access_role", id, "CREATE", actor,
                Map.of("code", code, "name", name, "permissions", permissions), CorrelationId.current()));
        return response(find(id));
    }

    @Transactional
    public RoleResponse update(UUID id, String ifMatch, String name, String description, List<String> permissions, UUID actor) {
        RoleRow current = find(id);
        EntityTags.check(ifMatch, current.version());
        requireEditable(current);
        requireKnown(permissions);
        Instant now = clock.instant();
        if (!store.updateRole(id, current.version(), name.strip(), blankToNull(description), actor, now)) {
            throw EntityTags.staleVersion();
        }
        List<String> before = store.rolePermissions(id);
        store.replaceRolePermissions(id, permissions);
        audit.record(AuditEntry.of("access_role", id, "UPDATE", actor,
                Map.of("name", Map.of("from", current.name(), "to", name), "permissions", Map.of("from", before, "to", permissions)),
                CorrelationId.current()));
        return response(find(id));
    }

    @Transactional
    public RoleResponse setActive(UUID id, String ifMatch, boolean active, UUID actor) {
        RoleRow current = find(id);
        EntityTags.check(ifMatch, current.version());
        requireEditable(current);
        if (current.active() != active) {
            if (!store.setRoleActive(id, current.version(), active, actor, clock.instant())) {
                throw EntityTags.staleVersion();
            }
            audit.record(AuditEntry.of("access_role", id, active ? "ACTIVATE" : "DEACTIVATE", actor, Map.of(), CorrelationId.current()));
        }
        return response(find(id));
    }

    private static void requireEditable(RoleRow role) {
        if (role.superRole() || role.system()) {
            throw ApiException.conflict(SYSTEM_ROLE, "The " + role.name() + " role cannot be changed");
        }
    }

    private static void requireKnown(List<String> permissions) {
        for (String permission : permissions) {
            if (!PermissionCatalog.ALL.contains(permission)) {
                throw ApiException.unprocessable(UNKNOWN_PERMISSION, "Unknown permission: " + permission);
            }
        }
    }

    private RoleRow find(UUID id) {
        return store.findRole(id).orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No role " + id));
    }

    private RoleResponse response(RoleRow row) {
        List<String> permissions = row.superRole() ? PermissionCatalog.ALL : store.rolePermissions(row.id());
        return new RoleResponse(row.id(), row.code(), row.name(), row.description(), row.superRole(), row.system(),
                row.active(), permissions, row.version());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
