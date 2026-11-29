package com.saravanan.erp.platform.events;

/**
 * Consumes one event type and version. Register an implementation as a Spring bean; the {@link
 * EventDispatcher} runs it inside a transaction together with the {@code processed_event} insert, so a
 * redelivered or replayed event is applied exactly once per consumer.
 *
 * <p>A handler throws to ask for a retry: nothing it wrote is kept, and the event is offered again.
 */
public interface EventHandler {

    /** Dotted event name without the version, for example {@code org.location.changed}. */
    String eventType();

    /** Contract version this handler understands. */
    int eventVersion();

    /** Applies the event. Runs in the dispatcher's transaction. */
    void handle(EventEnvelope event);

    /** Name stored in {@code processed_event.consumer}; stable across releases. At most 100 ASCII characters. */
    default String consumerName() {
        return getClass().getSimpleName();
    }

    default String topic() {
        return EventEnvelope.topic(eventType(), eventVersion());
    }
}
