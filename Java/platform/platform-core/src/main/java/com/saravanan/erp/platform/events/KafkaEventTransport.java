package com.saravanan.erp.platform.events;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.DisposableBean;

/**
 * Publishes to Kafka with an idempotent producer and {@code acks=all}, keyed by the outbox partition key so
 * events of one aggregate stay in order. The topic is {@code <eventType>.v<version>}.
 */
public class KafkaEventTransport implements EventTransport, DisposableBean {

    private final KafkaProducer<String, String> producer;
    private final long sendTimeoutMs;

    public KafkaEventTransport(String bootstrapServers, String clientId, Map<String, String> extra, long sendTimeoutMs) {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.CLIENT_ID_CONFIG, clientId);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 1);
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) Math.max(sendTimeoutMs, 10_000));
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) Math.min(sendTimeoutMs, 10_000));
        props.putAll(extra);
        this.producer = new KafkaProducer<>(props, new StringSerializer(), new StringSerializer());
        this.sendTimeoutMs = sendTimeoutMs;
    }

    @Override
    public void publish(String topic, String partitionKey, String payload) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, partitionKey, payload);
        record.headers().add("content-type", "application/json".getBytes(StandardCharsets.US_ASCII));
        producer.send(record).get(sendTimeoutMs, TimeUnit.MILLISECONDS);
    }

    @Override
    public void destroy() {
        producer.close(java.time.Duration.ofSeconds(5));
    }
}
