package com.saravanan.erp.platform.audit;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One audit row.
 *
 * @param entityType the table or aggregate, for example {@code location}
 * @param entityId the row that changed
 * @param action what happened: CREATE, UPDATE, ACTIVATE, DEACTIVATE and so on
 * @param reasonCode required for overrides, cancellations and adjustments; null otherwise
 * @param remarks free text, at most 500 characters
 * @param actorId the user's subject id
 * @param actorLocationId where the user acted, when known
 * @param changedFields field name to {@code {"from": .., "to": ..}} for edits, or the created values
 * @param correlationId the request's correlation id
 */
public record AuditEntry(
        String entityType,
        UUID entityId,
        String action,
        String reasonCode,
        String remarks,
        UUID actorId,
        UUID actorLocationId,
        Map<String, ?> changedFields,
        String correlationId) {

    public AuditEntry {
        Objects.requireNonNull(entityType, "entityType");
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(correlationId, "correlationId");
        if (remarks != null && remarks.length() > 500) {
            throw new IllegalArgumentException("remarks must be at most 500 characters");
        }
    }

    public static AuditEntry of(String entityType, UUID entityId, String action, UUID actorId,
                                Map<String, ?> changedFields, String correlationId) {
        return new AuditEntry(entityType, entityId, action, null, null, actorId, null, changedFields, correlationId);
    }
}
