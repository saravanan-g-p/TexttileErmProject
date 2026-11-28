package com.saravanan.erp.platform.events;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Event pipeline settings ({@code erp.events.*}).
 *
 * @param transport {@code http} (direct delivery between services on one PC, no broker), {@code kafka}
 *     (shared environments, decision A6) or {@code none} (events stay in the outbox)
 * @param token shared secret that {@code /internal/events/v1} requires; set it in the external config file.
 *     Required for {@code http}.
 * @param subscribers base URLs of the other services, for {@code http}
 * @param relay outbox relay schedule
 * @param kafka broker settings, for {@code kafka}
 */
@ConfigurationProperties("erp.events")
public record EventsProperties(
        @DefaultValue("http") String transport,
        String token,
        @DefaultValue List<String> subscribers,
        @DefaultValue Relay relay,
        @DefaultValue Kafka kafka) {

    public record Relay(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("1s") Duration interval,
            @DefaultValue("100") int batchSize,
            @DefaultValue("30s") Duration lease,
            @DefaultValue("30d") Duration archiveAfter,
            @DefaultValue("5s") Duration httpTimeout) {
    }

    public record Kafka(
            @DefaultValue("localhost:9092") String bootstrapServers,
            @DefaultValue("5") int maxAttempts,
            @DefaultValue Map<String, String> properties) {
    }

    public boolean tokenConfigured() {
        return token != null && !token.isBlank();
    }
}
