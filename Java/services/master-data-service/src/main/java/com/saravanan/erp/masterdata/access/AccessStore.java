package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.platform.id.UuidBytes;
import com.saravanan.erp.platform.security.PermissionCatalog;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for the access tables (V4). Every update is conditional on the row version the caller read. */
@Repository
public class AccessStore {

    private final JdbcClient jdbc;

    public AccessStore(javax.sql.DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public record UserRow(UUID id, String username, String displayName, String passwordHash, boolean mustChangePassword,
                          boolean allLocations, UUID defaultLocationId, int failedAttempts, Instant lockedUntil,
                          Instant lastLoginAt, boolean active, Instant createdAt, Instant updatedAt, int version) {
    }

    public record RoleRow(UUID id, String code, String name, String description, boolean superRole, boolean system,
                          boolean active, Instant createdAt, Instant updatedAt, int version) {
    }

    private static final String USER_COLUMNS = """
            id, username, display_name, password_hash, must_change_password, all_locations, default_location_id,
            failed_attempts, locked_until, last_login_at, is_active, created_at, updated_at, version
            """;

    private static UserRow user(ResultSet rs, int n) throws SQLException {
        return new UserRow(uuid(rs, "id"), rs.getString("username"), rs.getString("display_name"), rs.getString("password_hash"),
                rs.getBoolean("must_change_password"), rs.getBoolean("all_locations"), uuid(rs, "default_location_id"),
                rs.getInt("failed_attempts"), instant(rs, "locked_until"), instant(rs, "last_login_at"), rs.getBoolean("is_active"),
                instant(rs, "created_at"), instant(rs, "updated_at"), rs.getInt("version"));
    }

    private static RoleRow role(ResultSet rs, int n) throws SQLException {
        return new RoleRow(uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("description"),
                rs.getBoolean("is_super"), rs.getBoolean("is_system"), rs.getBoolean("is_active"),
                instant(rs, "created_at"), instant(rs, "updated_at"), rs.getInt("version"));
    }

    // ------------------------------------------------------------------ users

    public long countUsers() {
        return jdbc.sql("SELECT COUNT(*) FROM app_user").query(Long.class).single();
    }

    public Optional<UserRow> findUserByUsername(String username) {
        return jdbc.sql("SELECT " + USER_COLUMNS + " FROM app_user WHERE username = :u").param("u", username).query(AccessStore::user).optional();
    }

    public Optional<UserRow> findUser(UUID id) {
        return jdbc.sql("SELECT " + USER_COLUMNS + " FROM app_user WHERE id = :id").param("id", bytes(id)).query(AccessStore::user).optional();
    }

    public Optional<UserRow> findUserForUpdate(UUID id) {
        return jdbc.sql("SELECT " + USER_COLUMNS + " FROM app_user WHERE id = :id FOR UPDATE").param("id", bytes(id)).query(AccessStore::user).optional();
    }

    public List<UserRow> searchUsers(String query, Boolean active, int page, int size) {
        return jdbc.sql("SELECT " + USER_COLUMNS + " FROM app_user WHERE " + userFilter(query, active)
                        + " ORDER BY username LIMIT :limit OFFSET :offset")
                .params(userFilterParams(query, active)).param("limit", size).param("offset", (long) page * size)
                .query(AccessStore::user).list();
    }

    public long countUsers(String query, Boolean active) {
        return jdbc.sql("SELECT COUNT(*) FROM app_user WHERE " + userFilter(query, active))
                .params(userFilterParams(query, active)).query(Long.class).single();
    }

    private static String userFilter(String query, Boolean active) {
        StringBuilder where = new StringBuilder("TRUE");
        if (query != null && !query.isBlank()) {
            where.append(" AND (username LIKE :q OR display_name LIKE :q)");
        }
        if (active != null) {
            where.append(" AND is_active = :active");
        }
        return where.toString();
    }

    private static java.util.Map<String, Object> userFilterParams(String query, Boolean active) {
        java.util.Map<String, Object> params = new java.util.HashMap<>();
        if (query != null && !query.isBlank()) {
            params.put("q", query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (active != null) {
            params.put("active", active);
        }
        return params;
    }

    public void insertUser(UserRow row, UUID actor) {
        jdbc.sql("""
                INSERT INTO app_user (id, username, display_name, password_hash, must_change_password, all_locations,
                    default_location_id, failed_attempts, is_active, created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :username, :name, :hash, :mustChange, :all, :defaultLocation, 0, :active, :now, :actor, :now, :actor, 0)
                """)
                .param("id", bytes(row.id())).param("username", row.username()).param("name", row.displayName())
                .param("hash", row.passwordHash()).param("mustChange", row.mustChangePassword()).param("all", row.allLocations())
                .param("defaultLocation", bytes(row.defaultLocationId())).param("active", row.active())
                .param("now", ts(row.createdAt())).param("actor", bytes(actor))
                .update();
    }

    /** Returns false when the row's version moved on since the caller read it. */
    public boolean updateProfile(UUID id, int expectedVersion, String displayName, boolean allLocations, UUID defaultLocationId,
                                 UUID actor, Instant now) {
        return jdbc.sql("""
                UPDATE app_user SET display_name = :name, all_locations = :all, default_location_id = :defaultLocation,
                    updated_at = :now, updated_by = :actor, version = version + 1
                WHERE id = :id AND version = :version
                """)
                .param("name", displayName).param("all", allLocations).param("defaultLocation", bytes(defaultLocationId))
                .param("now", ts(now)).param("actor", bytes(actor)).param("id", bytes(id)).param("version", expectedVersion)
                .update() == 1;
    }

    public void setPassword(UUID id, String hash, boolean mustChange, UUID actor, Instant now) {
        jdbc.sql("""
                UPDATE app_user SET password_hash = :hash, must_change_password = :mustChange, failed_attempts = 0,
                    locked_until = NULL, updated_at = :now, updated_by = :actor, version = version + 1
                WHERE id = :id
                """)
                .param("hash", hash).param("mustChange", mustChange).param("now", ts(now)).param("actor", bytes(actor))
                .param("id", bytes(id)).update();
    }

    public boolean setActive(UUID id, int expectedVersion, boolean active, UUID actor, Instant now) {
        return jdbc.sql("""
                UPDATE app_user SET is_active = :active, updated_at = :now, updated_by = :actor, version = version + 1
                WHERE id = :id AND version = :version
                """)
                .param("active", active).param("now", ts(now)).param("actor", bytes(actor))
                .param("id", bytes(id)).param("version", expectedVersion).update() == 1;
    }

    public void unlock(UUID id, UUID actor, Instant now) {
        jdbc.sql("""
                UPDATE app_user SET failed_attempts = 0, locked_until = NULL, updated_at = :now, updated_by = :actor, version = version + 1
                WHERE id = :id
                """).param("now", ts(now)).param("actor", bytes(actor)).param("id", bytes(id)).update();
    }

    /** Sign-in bookkeeping; does not touch the version, so it never conflicts with an admin's edit. */
    public void recordFailedSignIn(UUID id, int failedAttempts, Instant lockedUntil) {
        jdbc.sql("UPDATE app_user SET failed_attempts = :attempts, locked_until = :until WHERE id = :id")
                .param("attempts", failedAttempts).param("until", ts(lockedUntil)).param("id", bytes(id)).update();
    }

    public void recordSignIn(UUID id, Instant now) {
        jdbc.sql("UPDATE app_user SET failed_attempts = 0, locked_until = NULL, last_login_at = :now WHERE id = :id")
                .param("now", ts(now)).param("id", bytes(id)).update();
    }

    public List<UUID> userRoleIds(UUID userId) {
        return jdbc.sql("SELECT role_id FROM app_user_role WHERE user_id = :id").param("id", bytes(userId))
                .query((rs, n) -> uuid(rs, "role_id")).list();
    }

    public List<UUID> userLocationIds(UUID userId) {
        return jdbc.sql("SELECT location_id FROM app_user_location WHERE user_id = :id ORDER BY location_id").param("id", bytes(userId))
                .query((rs, n) -> uuid(rs, "location_id")).list();
    }

    public void replaceUserRoles(UUID userId, Collection<UUID> roleIds) {
        jdbc.sql("DELETE FROM app_user_role WHERE user_id = :id").param("id", bytes(userId)).update();
        for (UUID roleId : new LinkedHashSet<>(roleIds)) {
            jdbc.sql("INSERT INTO app_user_role (user_id, role_id) VALUES (:user, :role)")
                    .param("user", bytes(userId)).param("role", bytes(roleId)).update();
        }
    }

    public void replaceUserLocations(UUID userId, Collection<UUID> locationIds) {
        jdbc.sql("DELETE FROM app_user_location WHERE user_id = :id").param("id", bytes(userId)).update();
        for (UUID locationId : new LinkedHashSet<>(locationIds)) {
            jdbc.sql("INSERT INTO app_user_location (user_id, location_id) VALUES (:user, :location)")
                    .param("user", bytes(userId)).param("location", bytes(locationId)).update();
        }
    }

    /** Active users holding an active super role, excluding {@code exceptUser}. */
    public long countOtherActiveAdmins(UUID exceptUser) {
        return jdbc.sql("""
                SELECT COUNT(DISTINCT u.id) FROM app_user u
                JOIN app_user_role ur ON ur.user_id = u.id JOIN access_role r ON r.id = ur.role_id
                WHERE u.is_active AND r.is_active AND r.is_super AND u.id <> :id
                """).param("id", bytes(exceptUser)).query(Long.class).single();
    }

    /** The permissions a user holds through active roles; every catalog permission for a super role. */
    public Set<String> effectivePermissions(UUID userId) {
        boolean superUser = jdbc.sql("""
                SELECT COUNT(*) FROM app_user_role ur JOIN access_role r ON r.id = ur.role_id
                WHERE ur.user_id = :id AND r.is_active AND r.is_super
                """).param("id", bytes(userId)).query(Long.class).single() > 0;
        if (superUser) {
            return new LinkedHashSet<>(PermissionCatalog.ALL);
        }
        List<String> granted = jdbc.sql("""
                SELECT DISTINCT p.permission FROM app_user_role ur JOIN access_role r ON r.id = ur.role_id
                JOIN access_role_permission p ON p.role_id = r.id
                WHERE ur.user_id = :id AND r.is_active ORDER BY p.permission
                """).param("id", bytes(userId)).query(String.class).list();
        Set<String> known = new LinkedHashSet<>();
        for (String permission : PermissionCatalog.ALL) {
            if (granted.contains(permission)) {
                known.add(permission);
            }
        }
        return known;
    }

    public boolean locationExists(UUID id) {
        return jdbc.sql("SELECT COUNT(*) FROM location WHERE id = :id AND is_active").param("id", bytes(id)).query(Long.class).single() > 0;
    }

    // ------------------------------------------------------------------ roles

    private static final String ROLE_COLUMNS = "id, code, name, description, is_super, is_system, is_active, created_at, updated_at, version";

    public List<RoleRow> roles() {
        return jdbc.sql("SELECT " + ROLE_COLUMNS + " FROM access_role ORDER BY is_super DESC, name").query(AccessStore::role).list();
    }

    public Optional<RoleRow> findRole(UUID id) {
        return jdbc.sql("SELECT " + ROLE_COLUMNS + " FROM access_role WHERE id = :id").param("id", bytes(id)).query(AccessStore::role).optional();
    }

    public List<RoleRow> findRoles(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<byte[]> keys = new ArrayList<>();
        for (UUID id : ids) {
            keys.add(bytes(id));
        }
        return jdbc.sql("SELECT " + ROLE_COLUMNS + " FROM access_role WHERE id IN (:ids)").param("ids", keys).query(AccessStore::role).list();
    }

    public boolean roleCodeExists(String code) {
        return jdbc.sql("SELECT COUNT(*) FROM access_role WHERE code = :code").param("code", code).query(Long.class).single() > 0;
    }

    public List<String> rolePermissions(UUID roleId) {
        return jdbc.sql("SELECT permission FROM access_role_permission WHERE role_id = :id ORDER BY permission")
                .param("id", bytes(roleId)).query(String.class).list();
    }

    public void insertRole(UUID id, String code, String name, String description, UUID actor, Instant now) {
        jdbc.sql("""
                INSERT INTO access_role (id, code, name, description, is_super, is_system, is_active, created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :code, :name, :description, FALSE, FALSE, TRUE, :now, :actor, :now, :actor, 0)
                """)
                .param("id", bytes(id)).param("code", code).param("name", name).param("description", description)
                .param("now", ts(now)).param("actor", bytes(actor)).update();
    }

    public boolean updateRole(UUID id, int expectedVersion, String name, String description, UUID actor, Instant now) {
        return jdbc.sql("""
                UPDATE access_role SET name = :name, description = :description, updated_at = :now, updated_by = :actor, version = version + 1
                WHERE id = :id AND version = :version
                """)
                .param("name", name).param("description", description).param("now", ts(now)).param("actor", bytes(actor))
                .param("id", bytes(id)).param("version", expectedVersion).update() == 1;
    }

    public boolean setRoleActive(UUID id, int expectedVersion, boolean active, UUID actor, Instant now) {
        return jdbc.sql("""
                UPDATE access_role SET is_active = :active, updated_at = :now, updated_by = :actor, version = version + 1
                WHERE id = :id AND version = :version
                """)
                .param("active", active).param("now", ts(now)).param("actor", bytes(actor))
                .param("id", bytes(id)).param("version", expectedVersion).update() == 1;
    }

    public void replaceRolePermissions(UUID roleId, Collection<String> permissions) {
        jdbc.sql("DELETE FROM access_role_permission WHERE role_id = :id").param("id", bytes(roleId)).update();
        for (String permission : new LinkedHashSet<>(permissions)) {
            jdbc.sql("INSERT INTO access_role_permission (role_id, permission) VALUES (:role, :permission)")
                    .param("role", bytes(roleId)).param("permission", permission).update();
        }
    }

    // ------------------------------------------------------------------ helpers

    static byte[] bytes(UUID id) {
        return id == null ? null : UuidBytes.toBytes(id);
    }

    static UUID uuid(ResultSet rs, String column) throws SQLException {
        byte[] value = rs.getBytes(column);
        return value == null ? null : UuidBytes.fromBytes(value);
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
