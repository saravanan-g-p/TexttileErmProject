package com.saravanan.erp.platform.outbox;

import com.saravanan.erp.platform.id.UuidBytes;
import com.saravanan.erp.platform.id.UuidV7;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes integration events to {@code outbox_event} inside the caller's transaction (decision A6), so an
 * event exists if and only if the business change committed. A relay publishes the rows later; there is
 * never a direct write to the broker.
 *
 * <p>The stored payload is the full envelope: {@code eventId} (the row id, reused on every redelivery and
 * replay), {@code eventType}, {@code eventVersion}, {@code occurredAt}, {@code producer},
 * {@code correlationId} and {@code data}. The Kafka topic is {@code <eventType>.v<eventVersion>}, for example
 * {@code org.location.changed.v1}.
 */
public class OutboxWriter {

    private static final Pattern EVENT_TYPE = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*){2,}");

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    private final String producer;

    public OutboxWriter(JdbcClient jdbc, ObjectMapper json, Clock clock, String producer) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.producer = Objects.requireNonNull(producer, "producer");
    }

    /**
     * Appends one event. Must run inside an existing transaction: an event written outside the business
     * transaction would break the outbox guarantee.
     *
     * @return the event id
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(OutboxEvent event, String correlationId) {
        Objects.requireNonNull(event, "event");
        if (!EVENT_TYPE.matcher(event.eventType()).matches()) {
            throw new IllegalArgumentException("Event type must look like domain.entity.action: " + event.eventType());
        }
        UUID eventId = UuidV7.generate();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", event.eventType());
        envelope.put("eventVersion", event.eventVersion());
        envelope.put("occurredAt", now.toString());
        envelope.put("producer", producer);
        envelope.put("correlationId", correlationId);
        envelope.put("data", event.data());

        jdbc.sql("""
                INSERT INTO outbox_event (id, event_type, event_version, aggregate_type, aggregate_id,
                                          partition_key, payload, correlation_id, created_at)
                VALUES (:id, :eventType, :eventVersion, :aggregateType, :aggregateId,
                        :partitionKey, CAST(:payload AS JSON), :correlationId, :createdAt)
                """)
                .param("id", UuidBytes.toBytes(eventId))
                .param("eventType", event.eventType())
                .param("eventVersion", event.eventVersion())
                .param("aggregateType", event.aggregateType())
                .param("aggregateId", UuidBytes.toBytes(event.aggregateId()))
                .param("partitionKey", event.partitionKey())
                .param("payload", json.writeValueAsString(envelope))
                .param("correlationId", correlationId)
                .param("createdAt", Timestamp.from(now))
                .update();
        return eventId;
    }
}
