package com.saravanan.erp.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class CorrelationIdCurrentTest {

    @AfterEach
    void clear() {
        MDC.remove(CorrelationId.MDC_KEY);
    }

    @Test
    void usesTheRequestIdWhenPresent() {
        MDC.put(CorrelationId.MDC_KEY, "req-123");
        assertThat(CorrelationId.current()).isEqualTo("req-123");
    }

    @Test
    void outsideARequestGeneratesAUuidV7() {
        assertThat(UUID.fromString(CorrelationId.current()).version()).isEqualTo(7);
    }

    @Test
    void neverReturnsAnUnsafeValue() {
        MDC.put(CorrelationId.MDC_KEY, "bad value\nwith newline");
        assertThat(CorrelationId.isValid(CorrelationId.current())).isTrue();
        assertThat(CorrelationId.current()).doesNotContain("\n");
    }
}
