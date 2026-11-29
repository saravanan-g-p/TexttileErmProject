package com.saravanan.erp.masterdata.access;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request and response bodies for sign-in, users, roles and permissions. */
public final class AccessDtos {

    public static final String USERNAME_PATTERN = "[a-z0-9][a-z0-9._-]{2,39}";
    public static final String ROLE_CODE_PATTERN = "[A-Z][A-Z0-9_]{1,39}";

    private AccessDtos() {
    }

    public record LoginRequest(@NotBlank @Size(max = 40) String username, @NotBlank @Size(max = 200) String password) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 200) String currentPassword,
                                        @NotBlank @Size(min = 8, max = 200) String newPassword) {
    }

    public record SessionUser(UUID id, String username, String displayName, List<String> permissions, boolean allLocations,
                              List<UUID> locationIds, UUID defaultLocationId, boolean mustChangePassword) {
    }

    public record LoginResponse(String accessToken, String tokenType, Instant expiresAt, SessionUser user) {
    }

    public record CreateUserRequest(
            @NotNull @Pattern(regexp = USERNAME_PATTERN, message = "must be 3 to 40 lower-case letters, digits, dots, hyphens or underscores") String username,
            @NotBlank @Size(max = 120) String displayName,
            @NotBlank @Size(min = 8, max = 200) String password,
            @NotNull List<UUID> roleIds,
            @NotNull Boolean allLocations,
            @NotNull List<UUID> locationIds,
            UUID defaultLocationId) {
    }

    public record UpdateUserRequest(
            @NotBlank @Size(max = 120) String displayName,
            @NotNull List<UUID> roleIds,
            @NotNull Boolean allLocations,
            @NotNull List<UUID> locationIds,
            UUID defaultLocationId) {
    }

    public record ResetPasswordRequest(@NotBlank @Size(min = 8, max = 200) String newPassword) {
    }

    public record UserResponse(UUID id, String username, String displayName, boolean active, boolean mustChangePassword,
                               boolean allLocations, List<UUID> locationIds, UUID defaultLocationId, List<UUID> roleIds,
                               boolean locked, Instant lockedUntil, Instant lastLoginAt, Instant createdAt, Instant updatedAt,
                               int version) {
    }

    public record UserPage(List<UserResponse> items, int page, int size, long totalItems, int totalPages) {
    }

    public record RoleRequest(
            @NotNull @Pattern(regexp = ROLE_CODE_PATTERN, message = "must be 2 to 40 upper-case letters, digits or underscores") String code,
            @NotBlank @Size(max = 80) String name,
            @Size(max = 300) String description,
            @NotNull List<String> permissions) {
    }

    public record UpdateRoleRequest(@NotBlank @Size(max = 80) String name, @Size(max = 300) String description,
                                    @NotNull List<String> permissions) {
    }

    public record RoleResponse(UUID id, String code, String name, String description, boolean superRole, boolean system,
                               boolean active, List<String> permissions, int version) {
    }

    public record PermissionGroup(String name, List<PermissionItem> permissions) {
    }

    public record PermissionItem(String code, String label) {
    }

    static List<PermissionGroup> groups(Map<String, Map<String, String>> catalog) {
        return catalog.entrySet().stream()
                .map(group -> new PermissionGroup(group.getKey(), group.getValue().entrySet().stream()
                        .map(item -> new PermissionItem(item.getKey(), item.getValue())).toList()))
                .toList();
    }
}
