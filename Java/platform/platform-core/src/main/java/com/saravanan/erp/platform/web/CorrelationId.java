package com.saravanan.erp.platform.web;

import com.saravanan.erp.platform.id.UuidV7;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/** Correlation id conventions shared by the gateway, services, HTTP clients and Kafka headers. */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    /** Matches the {@code correlation_id VARCHAR(64)} columns and keeps log lines safe to parse. */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._:-]{1,64}");

    private CorrelationId() {
    }

    public static boolean isValid(String value) {
        return value != null && VALID.matcher(value).matches();
    }

    /**
     * The current request's id, as set by {@link CorrelationIdFilter}. Work that runs outside a request (a
     * scheduled job, a test) gets a fresh UUIDv7, so the {@code NOT NULL} correlation columns always have
     * a traceable value.
     */
    public static String current() {
        String value = MDC.get(MDC_KEY);
        return isValid(value) ? value : UuidV7.generate().toString();
    }
}
