package com.saravanan.erp.platform.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The authenticated user behind the current request, as the subject id stored in {@code created_by},
 * {@code updated_by} and {@code audit_log.actor_id}. The resource-server configuration only accepts tokens
 * whose subject is a UUID, so the conversion here cannot fail for an authenticated API call.
 */
public final class CurrentActor {

    private CurrentActor() {
    }

    public static UUID id() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AuthenticationCredentialsNotFoundException("No authenticated user for this request");
        }
        return UUID.fromString(authentication.getName());
    }

    /** Claim listing the location ids a user may work at (set by the ERP sign-in service). */
    public static final String LOCATIONS_CLAIM = "locations";
    /** Claim set to true for users who may work at every location. */
    public static final String ALL_LOCATIONS_CLAIM = "allLocations";
    /** Claim with the user's display name. */
    public static final String NAME_CLAIM = "name";

    /** The display name from the token, or the subject when the token has none. */
    public static String displayName() {
        Jwt jwt = jwt();
        String name = jwt == null ? null : jwt.getClaimAsString(NAME_CLAIM);
        return name == null || name.isBlank() ? id().toString() : name;
    }

    public static Set<String> permissions() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return Set.of();
        }
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toUnmodifiableSet());
    }

    public static boolean has(String permission) {
        return permissions().contains(permission);
    }

    /** True when the user may act at the location (Phase 3 access scope). */
    public static boolean canAccessLocation(UUID locationId) {
        Jwt jwt = jwt();
        if (jwt == null || locationId == null) {
            return false;
        }
        if (Boolean.TRUE.equals(jwt.getClaimAsBoolean(ALL_LOCATIONS_CLAIM))) {
            return true;
        }
        Collection<String> locations = jwt.getClaimAsStringList(LOCATIONS_CLAIM);
        return locations != null && locations.contains(locationId.toString());
    }

    /** Throws 403 unless the user may act at the location. */
    public static void requireLocation(UUID locationId) {
        if (!canAccessLocation(locationId)) {
            throw new AccessDeniedException("You are not assigned to this location");
        }
    }

    /** The user's locations, or null when the user may act everywhere. */
    public static List<UUID> locationScope() {
        Jwt jwt = jwt();
        if (jwt == null || Boolean.TRUE.equals(jwt.getClaimAsBoolean(ALL_LOCATIONS_CLAIM))) {
            return null;
        }
        List<String> locations = jwt.getClaimAsStringList(LOCATIONS_CLAIM);
        return locations == null ? List.of() : locations.stream().map(UUID::fromString).toList();
    }

    private static Jwt jwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Jwt jwt ? jwt : null;
    }
}
