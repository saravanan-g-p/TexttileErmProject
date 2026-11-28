package com.saravanan.erp.platform.security;

import java.util.UUID;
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
}
