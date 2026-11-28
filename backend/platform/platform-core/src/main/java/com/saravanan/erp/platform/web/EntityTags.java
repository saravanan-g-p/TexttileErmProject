package com.saravanan.erp.platform.web;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Optimistic concurrency over HTTP: a resource's ETag is its row version, and every update must send it
 * back in {@code If-Match}. A missing header is 428 and a stale one 412 (RFC 9110 and RFC 6585), so a
 * client can never overwrite a change it has not seen.
 */
public final class EntityTags {

    public static final String PRECONDITION_REQUIRED = "PRECONDITION_REQUIRED";
    public static final String VERSION_MISMATCH = "VERSION_MISMATCH";

    private static final Pattern STRONG_TAG = Pattern.compile("\"(\\d{1,10})\"");

    private EntityTags() {
    }

    public static String of(int version) {
        return "\"" + version + "\"";
    }

    /** Returns the version named by {@code If-Match}, or throws the matching 428 or 412 problem. */
    public static int requireVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, PRECONDITION_REQUIRED,
                    "Send the If-Match header with the ETag from your last read");
        }
        Matcher matcher = STRONG_TAG.matcher(ifMatch.strip());
        if (!matcher.matches()) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, VERSION_MISMATCH,
                    "If-Match must be a single ETag returned by this API");
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, VERSION_MISMATCH,
                    "If-Match must be a single ETag returned by this API");
        }
    }

    /** Throws 412 unless the client's version is the current one. */
    public static void check(String ifMatch, int currentVersion) {
        if (requireVersion(ifMatch) != currentVersion) {
            throw staleVersion();
        }
    }

    public static ApiException staleVersion() {
        return new ApiException(HttpStatus.PRECONDITION_FAILED, VERSION_MISMATCH,
                "This record was changed by someone else. Read it again and retry");
    }
}
