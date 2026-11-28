package com.saravanan.erp.platform.events;

/**
 * Carries an outbox row to the other services. Kafka in shared environments (decision A6); direct HTTP
 * delivery for a single-PC local run, where no broker is installed. Both deliver at least once, and the
 * consumers' {@code processed_event} check makes redelivery harmless.
 */
public interface EventTransport {

    /**
     * Publishes one event. Returns normally only when every destination has accepted it; throws otherwise,
     * and the relay retries the same row (same event id) later.
     */
    void publish(String topic, String partitionKey, String payload) throws Exception;
}
