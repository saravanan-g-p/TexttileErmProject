package com.saravanan.erp.platform.events;

import com.saravanan.erp.platform.id.UuidBytes;
import com.saravanan.erp.platform.web.CorrelationId;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Delivers an incoming event to every local handler of its type and version (decision A6: idempotent
 * consumers). Each handler runs in its own transaction that first inserts {@code (event_id, consumer)} into
 * {@code processed_event}; a duplicate key means the event was already applied, so it is skipped. Events
 * with no local handler are acknowledged and ignored.
 */
public class EventDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(EventDispatcher.class);

    private final Map<String, List<EventHandler>> handlersByTopic;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Clock clock;

    public EventDispatcher(List<EventHandler> handlers, JdbcClient jdbc, TransactionTemplate transactions,
                           ObjectMapper json, Clock clock) {
        this.handlersByTopic = handlers.stream().collect(Collectors.groupingBy(EventHandler::topic));
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.json = Objects.requireNonNull(json, "json");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Topics this service consumes, for the Kafka subscription. */
    public Set<String> topics() {
        return handlersByTopic.keySet();
    }

    /** Parses and dispatches one envelope. Throws when a handler fails, so the transport retries. */
    public void dispatch(String payload) {
        dispatch(EventEnvelope.parse(json, payload));
    }

    public void dispatch(EventEnvelope event) {
        List<EventHandler> handlers = handlersByTopic.getOrDefault(event.topic(), List.of());
        String previous = MDC.get(CorrelationId.MDC_KEY);
        if (CorrelationId.isValid(event.correlationId())) {
            MDC.put(CorrelationId.MDC_KEY, event.correlationId());
        }
        try {
            for (EventHandler handler : handlers) {
                transactions.executeWithoutResult(status -> {
                    if (markProcessed(event, handler)) {
                        handler.handle(event);
                    } else {
                        LOG.debug("Event {} already processed by {}", event.eventId(), handler.consumerName());
                    }
                });
            }
        } finally {
            if (previous == null) {
                MDC.remove(CorrelationId.MDC_KEY);
            } else {
                MDC.put(CorrelationId.MDC_KEY, previous);
            }
        }
    }

    private boolean markProcessed(EventEnvelope event, EventHandler handler) {
        try {
            jdbc.sql("INSERT INTO processed_event (event_id, consumer, processed_at) VALUES (:id, :consumer, :at)")
                    .param("id", UuidBytes.toBytes(event.eventId()))
                    .param("consumer", handler.consumerName())
                    .param("at", Timestamp.from(clock.instant().truncatedTo(ChronoUnit.MICROS)))
                    .update();
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }
}
