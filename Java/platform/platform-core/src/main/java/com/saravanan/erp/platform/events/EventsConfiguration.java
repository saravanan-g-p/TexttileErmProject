package com.saravanan.erp.platform.events;

import java.time.Clock;
import java.util.List;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The event pipeline for a service (decision A6): outbox relay, transport, dispatcher and the consumer side
 * for the chosen transport. Import it from the service application next to the persistence configuration.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(EventsProperties.class)
@Import(InternalEventController.class)
public class EventsConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(EventsConfiguration.class);

    @Bean
    EventDispatcher eventDispatcher(List<EventHandler> handlers, DataSource dataSource,
                                    PlatformTransactionManager transactionManager, ObjectMapper objectMapper, Clock clock) {
        return new EventDispatcher(handlers, JdbcClient.create(dataSource), new TransactionTemplate(transactionManager),
                objectMapper, clock);
    }

    @Bean
    EventTransport eventTransport(EventsProperties properties, @Value("${spring.application.name}") String serviceName) {
        return switch (properties.transport()) {
            case "kafka" -> new KafkaEventTransport(properties.kafka().bootstrapServers(), serviceName,
                    properties.kafka().properties(), properties.relay().httpTimeout().toMillis());
            case "http" -> {
                if (!properties.tokenConfigured()) {
                    throw new IllegalStateException("erp.events.token must be set for the http event transport");
                }
                yield new HttpEventTransport(properties.subscribers(), properties.token(), properties.relay().httpTimeout());
            }
            case "none" -> (topic, key, payload) -> {
                throw new IllegalStateException("Event transport is 'none'; events stay in the outbox");
            };
            default -> throw new IllegalStateException("Unknown erp.events.transport: " + properties.transport());
        };
    }

    @Bean
    OutboxRelay outboxRelay(DataSource dataSource, PlatformTransactionManager transactionManager, EventTransport transport,
                            Clock clock, EventsProperties properties, @Value("${spring.application.name}") String serviceName) {
        EventsProperties.Relay relay = properties.relay();
        return new OutboxRelay(JdbcClient.create(dataSource), new TransactionTemplate(transactionManager), transport, clock,
                serviceName, relay.lease(), relay.batchSize(), relay.archiveAfter());
    }

    @Bean
    @ConditionalOnProperty(name = "erp.events.transport", havingValue = "kafka")
    KafkaEventConsumer kafkaEventConsumer(EventDispatcher dispatcher, EventsProperties properties,
                                          @Value("${spring.application.name}") String serviceName) {
        return new KafkaEventConsumer(dispatcher, properties.kafka().bootstrapServers(), serviceName,
                properties.kafka().properties(), properties.kafka().maxAttempts());
    }

    @Bean
    SchedulingConfigurer outboxRelaySchedule(OutboxRelay relay, EventsProperties properties) {
        return (ScheduledTaskRegistrar registrar) -> {
            if (!properties.relay().enabled() || "none".equals(properties.transport())) {
                return;
            }
            registrar.addFixedDelayTask(() -> {
                try {
                    while (relay.runOnce() >= properties.relay().batchSize()) {
                        // keep draining while full batches come back
                    }
                } catch (RuntimeException e) {
                    LOG.warn("Outbox relay pass failed: {}", e.toString());
                }
            }, properties.relay().interval());
            registrar.addFixedDelayTask(() -> {
                try {
                    relay.archive();
                } catch (RuntimeException e) {
                    LOG.warn("Outbox archive pass failed: {}", e.toString());
                }
            }, java.time.Duration.ofHours(1));
        };
    }
}
