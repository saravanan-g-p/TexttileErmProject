package com.saravanan.erp.platform.events;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * An integration event as it travels between services: the envelope {@link
 * com.saravanan.erp.platform.outbox.OutboxWriter} stores, parsed back. {@code data} stays a JSON tree so a
 * handler binds it to its own record type and ignores fields it does not know (additive changes keep the
 * version).
 */
public record EventEnvelope(
        UUID eventId,
        String eventType,
        int eventVersion,
        Instant occurredAt,
        String producer,
        String correlationId,
        JsonNode data) {

    public EventEnvelope {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(data, "data");
    }

    /** The Kafka topic and HTTP routing name, for example {@code org.location.changed.v1}. */
    public String topic() {
        return topic(eventType, eventVersion);
    }

    public static String topic(String eventType, int eventVersion) {
        return eventType + ".v" + eventVersion;
    }

    public static EventEnvelope parse(ObjectMapper json, String payload) {
        JsonNode root = json.readTree(payload);
        JsonNode id = root.get("eventId");
        JsonNode type = root.get("eventType");
        JsonNode version = root.get("eventVersion");
        JsonNode data = root.get("data");
        if (id == null || type == null || version == null || data == null) {
            throw new IllegalArgumentException("Not an event envelope: eventId, eventType, eventVersion and data are required");
        }
        JsonNode occurred = root.get("occurredAt");
        JsonNode producer = root.get("producer");
        JsonNode correlation = root.get("correlationId");
        return new EventEnvelope(UUID.fromString(id.asString()), type.asString(), version.asInt(),
                occurred == null || occurred.isNull() ? null : Instant.parse(occurred.asString()),
                producer == null || producer.isNull() ? null : producer.asString(),
                correlation == null || correlation.isNull() ? null : correlation.asString(),
                data);
    }

    /** Binds {@code data} to the handler's record type. */
    public <T> T dataAs(ObjectMapper json, Class<T> type) {
        return json.treeToValue(data, type);
    }
}
