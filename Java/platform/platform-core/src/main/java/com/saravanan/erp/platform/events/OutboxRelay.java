package com.saravanan.erp.platform.events;

import com.saravanan.erp.platform.id.UuidBytes;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes committed outbox rows in creation order (decision A6). One relay per service is active at a
 * time, through {@code outbox_relay_lease}: an instance takes the lease when it is free or expired, and every
 * takeover raises the fencing token, so a paused former owner cannot mark rows after losing the lease (M9).
 *
 * <p>A failed publish stops the batch, so events of one service are never published out of order; the row
 * keeps its id and is offered again on the next run. Published rows older than the retention are moved to
 * {@code outbox_event_archive}, never deleted outright (M10).
 */
public class OutboxRelay {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final EventTransport transport;
    private final Clock clock;
    private final String relayName;
    private final String instanceId;
    private final Duration leaseDuration;
    private final int batchSize;
    private final Duration archiveAfter;
    private long fencingToken = -1;

    public OutboxRelay(JdbcClient jdbc, TransactionTemplate transactions, EventTransport transport, Clock clock,
                       String relayName, Duration leaseDuration, int batchSize, Duration archiveAfter) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.relayName = Objects.requireNonNull(relayName, "relayName");
        this.instanceId = relayName + "-" + UUID.randomUUID();
        this.leaseDuration = leaseDuration;
        this.batchSize = batchSize;
        this.archiveAfter = archiveAfter;
    }

    private record Row(byte[] id, String eventType, int eventVersion, String partitionKey, String payload) {
    }

    /** One relay pass. Returns the number of rows published. */
    public synchronized int runOnce() {
        if (!holdLease()) {
            return 0;
        }
        List<Row> rows = jdbc.sql("""
                SELECT id, event_type, event_version, partition_key, CAST(payload AS CHAR) AS payload
                FROM outbox_event WHERE published_at IS NULL ORDER BY created_at, id LIMIT :limit
                """)
                .param("limit", batchSize)
                .query((rs, n) -> new Row(rs.getBytes("id"), rs.getString("event_type"), rs.getInt("event_version"),
                        rs.getString("partition_key"), rs.getString("payload")))
                .list();
        int published = 0;
        for (Row row : rows) {
            String topic = EventEnvelope.topic(row.eventType(), row.eventVersion());
            try {
                transport.publish(topic, row.partitionKey(), row.payload());
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                recordFailure(row, e);
                break;
            }
            if (!markPublished(row)) {
                LOG.warn("Outbox relay {} lost its lease while publishing", relayName);
                fencingToken = -1;
                break;
            }
            published++;
        }
        return published;
    }

    /** Moves published rows older than the retention to the archive. Returns the number moved. */
    public int archive() {
        if (!holdLease()) {
            return 0;
        }
        Timestamp cutoff = Timestamp.from(now().minus(archiveAfter));
        Timestamp archivedAt = Timestamp.from(now());
        Integer moved = transactions.execute(status -> {
            int copied = jdbc.sql("""
                    INSERT INTO outbox_event_archive (id, event_type, event_version, aggregate_type, aggregate_id,
                        partition_key, payload, correlation_id, created_at, published_at, attempts, last_error, archived_at)
                    SELECT id, event_type, event_version, aggregate_type, aggregate_id, partition_key, payload,
                        correlation_id, created_at, published_at, attempts, last_error, :archivedAt
                    FROM outbox_event WHERE published_at IS NOT NULL AND published_at < :cutoff
                    ORDER BY published_at LIMIT 1000
                    """).param("archivedAt", archivedAt).param("cutoff", cutoff).update();
            if (copied > 0) {
                jdbc.sql("""
                        DELETE o FROM outbox_event o JOIN outbox_event_archive a ON a.id = o.id
                        WHERE o.published_at IS NOT NULL AND o.published_at < :cutoff
                        """).param("cutoff", cutoff).update();
            }
            return copied;
        });
        return moved == null ? 0 : moved;
    }

    private boolean holdLease() {
        Instant now = now();
        Timestamp until = Timestamp.from(now.plus(leaseDuration));
        Boolean held = transactions.execute(status -> {
            jdbc.sql("""
                    INSERT IGNORE INTO outbox_relay_lease (relay_name, owner_instance, lease_until, fencing_token)
                    VALUES (:name, '', :past, 0)
                    """).param("name", relayName).param("past", Timestamp.from(Instant.EPOCH.plusSeconds(1))).update();
            record Lease(String owner, Instant until, long token) {
            }
            Lease lease = jdbc.sql("SELECT owner_instance, lease_until, fencing_token FROM outbox_relay_lease WHERE relay_name = :name FOR UPDATE")
                    .param("name", relayName)
                    .query((rs, n) -> new Lease(rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getLong(3)))
                    .single();
            if (lease.owner().equals(instanceId)) {
                jdbc.sql("UPDATE outbox_relay_lease SET lease_until = :until WHERE relay_name = :name")
                        .param("until", until).param("name", relayName).update();
                fencingToken = lease.token();
                return true;
            }
            if (lease.until().isAfter(now)) {
                return false;
            }
            long token = lease.token() + 1;
            jdbc.sql("UPDATE outbox_relay_lease SET owner_instance = :owner, lease_until = :until, fencing_token = :token WHERE relay_name = :name")
                    .param("owner", instanceId).param("until", until).param("token", token).param("name", relayName).update();
            fencingToken = token;
            return true;
        });
        return Boolean.TRUE.equals(held);
    }

    /** Marks the row published only while this instance still holds the lease with its fencing token. */
    private boolean markPublished(Row row) {
        Boolean marked = transactions.execute(status -> {
            Long current = jdbc.sql("SELECT fencing_token FROM outbox_relay_lease WHERE relay_name = :name AND owner_instance = :owner FOR UPDATE")
                    .param("name", relayName).param("owner", instanceId)
                    .query(Long.class).optional().orElse(null);
            if (current == null || current != fencingToken) {
                return false;
            }
            jdbc.sql("UPDATE outbox_event SET published_at = :at, attempts = attempts + 1, last_error = NULL WHERE id = :id AND published_at IS NULL")
                    .param("at", Timestamp.from(now())).param("id", row.id()).update();
            return true;
        });
        return Boolean.TRUE.equals(marked);
    }

    private void recordFailure(Row row, Exception e) {
        String message = e.getClass().getSimpleName() + ": " + e.getMessage();
        String error = message.length() > 1000 ? message.substring(0, 1000) : message;
        LOG.warn("Outbox relay {} could not publish event {}: {}", relayName, UuidBytes.fromBytes(row.id()), error);
        transactions.executeWithoutResult(status -> jdbc.sql(
                        "UPDATE outbox_event SET attempts = attempts + 1, last_error = :error WHERE id = :id")
                .param("error", error).param("id", row.id()).update());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
