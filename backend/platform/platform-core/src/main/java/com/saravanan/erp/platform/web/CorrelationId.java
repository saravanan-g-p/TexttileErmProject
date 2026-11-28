package com.saravanan.erp.platform.web;

import java.util.regex.Pattern;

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
}
