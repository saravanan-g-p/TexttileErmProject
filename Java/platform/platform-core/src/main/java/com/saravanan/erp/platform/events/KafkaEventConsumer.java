package com.saravanan.erp.platform.events;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Reads this service's topics and hands each record to the {@link EventDispatcher}. Offsets are committed
 * only after a record was applied, so a crash replays it (and {@code processed_event} skips it). A record
 * that still fails after {@code maxAttempts} is copied to {@code <topic>.dlq} with the error, then
 * committed, so one bad event cannot stop the partition (decision A6).
 */
public class KafkaEventConsumer implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(KafkaEventConsumer.class);

    private final EventDispatcher dispatcher;
    private final Properties consumerProps = new Properties();
    private final Properties producerProps = new Properties();
    private final int maxAttempts;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile KafkaConsumer<String, String> consumer;
    private Thread worker;

    public KafkaEventConsumer(EventDispatcher dispatcher, String bootstrapServers, String groupId,
                              Map<String, String> extra, int maxAttempts) {
        this.dispatcher = dispatcher;
        this.maxAttempts = Math.max(1, maxAttempts);
        consumerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        consumerProps.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        consumerProps.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        consumerProps.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 50);
        consumerProps.putAll(extra);
        producerProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        producerProps.put(ProducerConfig.ACKS_CONFIG, "all");
        producerProps.putAll(extra);
    }

    @Override
    public void start() {
        if (dispatcher.topics().isEmpty() || !running.compareAndSet(false, true)) {
            return;
        }
        worker = Thread.ofPlatform().name("erp-kafka-consumer").daemon(true).start(this::run);
    }

    private void run() {
        try (KafkaConsumer<String, String> kafka = new KafkaConsumer<>(consumerProps, new StringDeserializer(), new StringDeserializer());
             KafkaProducer<String, String> dlq = new KafkaProducer<>(producerProps, new StringSerializer(), new StringSerializer())) {
            consumer = kafka;
            kafka.subscribe(new ArrayList<>(dispatcher.topics()));
            while (running.get()) {
                ConsumerRecords<String, String> records = kafka.poll(Duration.ofSeconds(1));
                for (ConsumerRecord<String, String> record : records) {
                    apply(record, dlq);
                }
                if (!records.isEmpty()) {
                    kafka.commitSync();
                }
            }
        } catch (WakeupException stopping) {
            // stop() woke the poll
        } catch (RuntimeException e) {
            LOG.error("Kafka consumer stopped", e);
        } finally {
            running.set(false);
        }
    }

    private void apply(ConsumerRecord<String, String> record, KafkaProducer<String, String> dlq) {
        for (int attempt = 1; ; attempt++) {
            try {
                dispatcher.dispatch(record.value());
                return;
            } catch (RuntimeException e) {
                if (attempt >= maxAttempts) {
                    LOG.error("Event on {} offset {} failed {} times; sent to DLQ", record.topic(), record.offset(), attempt, e);
                    ProducerRecord<String, String> dead = new ProducerRecord<>(record.topic() + ".dlq", record.key(), record.value());
                    String error = String.valueOf(e.getMessage());
                    dead.headers().add("erp-error", error.substring(0, Math.min(error.length(), 500)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    try {
                        dlq.send(dead).get();
                    } catch (Exception sendFailure) {
                        throw new IllegalStateException("Could not write to the DLQ", sendFailure);
                    }
                    return;
                }
                sleep(Math.min(200L * attempt * attempt, 5_000L));
            }
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void stop() {
        running.set(false);
        KafkaConsumer<String, String> current = consumer;
        if (current != null) {
            current.wakeup();
        }
        if (worker != null) {
            try {
                worker.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }
}
