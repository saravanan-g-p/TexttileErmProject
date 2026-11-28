package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.masterdata.access.AccessDtos.UserPage;
import com.saravanan.erp.masterdata.access.AccessDtos.UserResponse;
import com.saravanan.erp.masterdata.access.AccessStore.RoleRow;
import com.saravanan.erp.masterdata.access.AccessStore.UserRow;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import com.saravanan.erp.platform.web.EntityTags;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** ERP users: create, edit roles and locations, reset passwords, unlock, activate and deactivate. */
@Service
public class UserService {

    public static final String NOT_FOUND = "USER_NOT_FOUND";
    public static final String USERNAME_TAKEN = "USERNAME_TAKEN";
    public static final String ROLE_NOT_FOUND = "ROLE_NOT_FOUND";
    public static final String LOCATION_NOT_FOUND = "LOCATION_NOT_FOUND";
    public static final String DEFAULT_LOCATION_NOT_ASSIGNED = "DEFAULT_LOCATION_NOT_ASSIGNED";
    public static final String LAST_ADMIN = "LAST_ADMIN";
    public static final String CANNOT_DEACTIVATE_SELF = "CANNOT_DEACTIVATE_SELF";

    private final AccessStore store;
    private final PasswordEncoder passwords;
    private final AuditWriter audit;
    private final Clock clock;

    public UserService(AccessStore store, PasswordEncoder passwords, AuditWriter audit, Clock clock) {
        this.store = store;
        this.passwords = passwords;
        this.audit = audit;
        this.clock = clock;
    }

    public record UserDetails(String displayName, List<UUID> roleIds, boolean allLocations, List<UUID> locationIds,
                              UUID defaultLocationId) {
    }

    @Transactional(readOnly = true)
    public UserPage search(String query, Boolean active, int page, int size) {
        long total = store.countUsers(query, active);
        List<UserResponse> items = store.searchUsers(query, active, page, size).stream().map(this::response).toList();
        return new UserPage(items, page, size, total, (int) ((total + size - 1) / size));
    }

    @Transactional(readOnly = true)
    public UserResponse get(UUID id) {
        return response(find(id));
    }

    @Transactional
    public UserResponse create(String username, String password, UserDetails details, UUID actor) {
        PasswordPolicy.check(password, username);
        validate(details);
        if (store.findUserByUsername(username).isPresent()) {
            throw usernameTaken(username);
        }
        Instant now = clock.instant();
        UUID id = UuidV7.generate();
        UserRow row = new UserRow(id, username, details.displayName().strip(), passwords.encode(password), true,
                details.allLocations(), details.defaultLocationId(), 0, null, null, true, now, now, 0);
        try {
            store.insertUser(row, actor);
        } catch (DuplicateKeyException e) {
            throw usernameTaken(username);
        }
        store.replaceUserRoles(id, details.roleIds());
        store.replaceUserLocations(id, details.allLocations() ? List.of() : details.locationIds());
        audit.record(AuditEntry.of("app_user", id, "CREATE", actor, snapshot(details, username), CorrelationId.current()));
        return response(find(id));
    }

    @Transactional
    public UserResponse update(UUID id, String ifMatch, UserDetails details, UUID actor) {
        UserRow current = find(id);
        EntityTags.check(ifMatch, current.version());
        validate(details);
        requireAdminRemains(current, details.roleIds(), true);
        Instant now = clock.instant();
        if (!store.updateProfile(id, current.version(), details.displayName().strip(), details.allLocations(),
                details.defaultLocationId(), actor, now)) {
            throw EntityTags.staleVersion();
        }
        store.replaceUserRoles(id, details.roleIds());
        store.replaceUserLocations(id, details.allLocations() ? List.of() : details.locationIds());
        audit.record(AuditEntry.of("app_user", id, "UPDATE", actor, snapshot(details, current.username()), CorrelationId.current()));
        return response(find(id));
    }

    @Transactional
    public UserResponse resetPassword(UUID id, String newPassword, UUID actor) {
        UserRow current = find(id);
        PasswordPolicy.check(newPassword, current.username());
        store.setPassword(id, passwords.encode(newPassword), true, actor, clock.instant());
        audit.record(AuditEntry.of("app_user", id, "PASSWORD_RESET", actor, Map.of(), CorrelationId.current()));
        return response(find(id));
    }

    @Transactional
    public UserResponse unlock(UUID id, UUID actor) {
        find(id);
        store.unlock(id, actor, clock.instant());
        audit.record(AuditEntry.of("app_user", id, "UNLOCK", actor, Map.of(), CorrelationId.current()));
        return response(find(id));
    }

    @Transactional
    public UserResponse setActive(UUID id, String ifMatch, boolean active, UUID actor) {
        UserRow current = find(id);
        EntityTags.check(ifMatch, current.version());
        if (current.active() == active) {
            return response(current);
        }
        if (!active) {
            if (id.equals(actor)) {
                throw ApiException.conflict(CANNOT_DEACTIVATE_SELF, "You cannot deactivate your own account");
            }
            requireAdminRemains(current, List.of(), false);
        }
        if (!store.setActive(id, current.version(), active, actor, clock.instant())) {
            throw EntityTags.staleVersion();
        }
        audit.record(AuditEntry.of("app_user", id, active ? "ACTIVATE" : "DEACTIVATE", actor, Map.of(), CorrelationId.current()));
        return response(find(id));
    }

    private void validate(UserDetails details) {
        List<RoleRow> roles = store.findRoles(new LinkedHashSet<>(details.roleIds()));
        if (roles.size() != new LinkedHashSet<>(details.roleIds()).size()) {
            throw ApiException.unprocessable(ROLE_NOT_FOUND, "One or more roles do not exist");
        }
        if (!details.allLocations()) {
            for (UUID location : details.locationIds()) {
                if (!store.locationExists(location)) {
                    throw ApiException.unprocessable(LOCATION_NOT_FOUND, "No active location " + location);
                }
            }
        }
        if (details.defaultLocationId() != null) {
            if (!store.locationExists(details.defaultLocationId())) {
                throw ApiException.unprocessable(LOCATION_NOT_FOUND, "No active location " + details.defaultLocationId());
            }
            if (!details.allLocations() && !details.locationIds().contains(details.defaultLocationId())) {
                throw ApiException.unprocessable(DEFAULT_LOCATION_NOT_ASSIGNED, "The default location must be one of the user's locations");
            }
        }
    }

    /** Refuses a change that would leave no active user with the administrator role. */
    private void requireAdminRemains(UserRow user, List<UUID> newRoleIds, boolean staysActive) {
        boolean wasAdmin = store.findRoles(store.userRoleIds(user.id())).stream().anyMatch(r -> r.superRole() && r.active());
        boolean staysAdmin = staysActive && store.findRoles(new LinkedHashSet<>(newRoleIds)).stream().anyMatch(r -> r.superRole() && r.active());
        if (user.active() && wasAdmin && !staysAdmin && store.countOtherActiveAdmins(user.id()) == 0) {
            throw ApiException.conflict(LAST_ADMIN, "At least one active user must keep the administrator role");
        }
    }

    private UserRow find(UUID id) {
        return store.findUser(id).orElseThrow(() -> ApiException.notFound(NOT_FOUND, "No user " + id));
    }

    private UserResponse response(UserRow row) {
        boolean locked = row.lockedUntil() != null && row.lockedUntil().isAfter(clock.instant());
        return new UserResponse(row.id(), row.username(), row.displayName(), row.active(), row.mustChangePassword(),
                row.allLocations(), store.userLocationIds(row.id()), row.defaultLocationId(), store.userRoleIds(row.id()),
                locked, locked ? row.lockedUntil() : null, row.lastLoginAt(), row.createdAt(), row.updatedAt(), row.version());
    }

    private static Map<String, Object> snapshot(UserDetails details, String username) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("username", username);
        fields.put("displayName", details.displayName());
        fields.put("roleIds", details.roleIds().stream().map(UUID::toString).toList());
        fields.put("allLocations", details.allLocations());
        fields.put("locationIds", details.locationIds().stream().map(UUID::toString).toList());
        fields.put("defaultLocationId", details.defaultLocationId() == null ? null : details.defaultLocationId().toString());
        return fields;
    }

    private static ApiException usernameTaken(String username) {
        return ApiException.conflict(USERNAME_TAKEN, "Username already in use: " + username);
    }
}
