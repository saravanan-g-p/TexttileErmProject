package com.saravanan.erp.platform.persistence;

import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.idempotency.IdempotencyService;
import com.saravanan.erp.platform.numbering.DocumentNumbers;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import java.time.Clock;
import java.time.Month;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Writers for the shared technical tables (Phase 3, Section 2). Import it from a service that changes
 * business data: every change writes its audit row and its outbox event in the same transaction.
 */
@Configuration(proxyBeanMethods = false)
public class PlatformPersistenceConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    OutboxWriter outboxWriter(DataSource dataSource, ObjectMapper objectMapper, Clock clock,
                              @Value("${spring.application.name}") String producer) {
        return new OutboxWriter(JdbcClient.create(dataSource), objectMapper, clock, producer);
    }

    @Bean
    IdempotencyService idempotencyService(DataSource dataSource, ObjectMapper objectMapper, Clock clock) {
        return new IdempotencyService(JdbcClient.create(dataSource), objectMapper, clock);
    }

    /** [PENDING-P3] Default number pattern and financial-year start until the formats are approved. */
    @Bean
    DocumentNumbers documentNumbers(DataSource dataSource, Clock clock,
                                    @Value("${erp.documents.default-pattern:{TYPE}/{LOC}/{FY}/{SEQ:5}}") String pattern,
                                    @Value("${erp.documents.fy-start-month:4}") int fyStartMonth) {
        return new DocumentNumbers(JdbcClient.create(dataSource), clock, pattern, Month.of(fyStartMonth));
    }

    @Bean
    AuditWriter auditWriter(DataSource dataSource, ObjectMapper objectMapper, Clock clock) {
        return new AuditWriter(JdbcClient.create(dataSource), objectMapper, clock);
    }
}
