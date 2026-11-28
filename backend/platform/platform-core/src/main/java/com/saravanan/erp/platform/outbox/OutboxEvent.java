package com.saravanan.erp.platform.outbox;

import java.util.Objects;
import java.util.UUID;

/**
 * One integration event to publish.
 *
 * @param eventType dotted name without the version, for example {@code org.location.changed}
 * @param eventVersion contract version; additive changes keep it, breaking changes add a new one
 * @param aggregateType the kind of record that changed, for example {@code location}
 * @param aggregateId the id of that record
 * @param partitionKey Kafka key; events that must stay in order share a key
 * @param data the payload, serialised as JSON
 */
public record OutboxEvent(
        String eventType, int eventVersion, String aggregateType, UUID aggregateId, String partitionKey, Object data) {

    public OutboxEvent {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(partitionKey, "partitionKey");
        Objects.requireNonNull(data, "data");
        if (eventVersion < 1) {
            throw new IllegalArgumentException("eventVersion must be positive");
        }
    }
}
