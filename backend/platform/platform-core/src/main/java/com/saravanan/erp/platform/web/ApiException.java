package com.saravanan.erp.platform.web;

import java.util.Objects;
import org.springframework.http.HttpStatus;

/**
 * A request the service refuses for a business or protocol reason. Rendered as RFC 9457 Problem Details
 * with a stable {@code code} the frontend maps to a message (Phase 2, Section 8.6).
 *
 * <p>The {@code detail} text is shown to API callers, so it must never contain personal data or values
 * from other tenants' rows.
 */
public class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = Objects.requireNonNull(status, "status");
        this.code = Objects.requireNonNull(code, "code");
    }

    public static ApiException notFound(String code, String detail) {
        return new ApiException(HttpStatus.NOT_FOUND, code, detail);
    }

    public static ApiException conflict(String code, String detail) {
        return new ApiException(HttpStatus.CONFLICT, code, detail);
    }

    public static ApiException unprocessable(String code, String detail) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, detail);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
