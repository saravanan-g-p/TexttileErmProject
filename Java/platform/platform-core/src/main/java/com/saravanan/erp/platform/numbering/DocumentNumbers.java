package com.saravanan.erp.platform.numbering;

import com.saravanan.erp.platform.id.UuidBytes;
import com.saravanan.erp.platform.time.BusinessCalendar;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gap-free document numbers per series and period (decision A11).
 *
 * <p>The series for a document type and location is looked up in {@code document_series}: a series scoped
 * to the location wins over one with no scope. When none exists, one is created with the configured default
 * pattern. <b>[PENDING-P3]</b> The default pattern and the April financial-year reset are provisional until
 * the number formats are approved; changing {@code format_pattern} on the series row changes the numbers
 * issued from then on.
 *
 * <p>Pattern tokens: {@code {TYPE}} document type, {@code {LOC}} location code, {@code {FY}} financial
 * year (for example {@code 2026-27}), {@code {SEQ:n}} the counter zero-padded to n digits.
 */
public class DocumentNumbers {

    private static final Pattern SEQ = Pattern.compile("\\{SEQ(?::(\\d{1,2}))?}");
    private static final UUID SYSTEM_ACTOR = UuidBytes.NIL;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final String defaultPattern;
    private final Month fyStartMonth;

    public DocumentNumbers(JdbcClient jdbc, Clock clock, String defaultPattern, Month fyStartMonth) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.defaultPattern = Objects.requireNonNull(defaultPattern, "defaultPattern");
        this.fyStartMonth = Objects.requireNonNull(fyStartMonth, "fyStartMonth");
        if (!SEQ.matcher(defaultPattern).find()) {
            throw new IllegalArgumentException("The document number pattern needs a {SEQ} token: " + defaultPattern);
        }
    }

    /** Allocates the next number. Must run in the transaction that inserts the document. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String documentType, UUID locationId, String locationCode, LocalDate businessDate) {
        Objects.requireNonNull(documentType, "documentType");
        Objects.requireNonNull(businessDate, "businessDate");
        Series series = findSeries(documentType, locationId);
        if (series == null) {
            createDefaultSeries(documentType, locationId);
            series = findSeries(documentType, locationId);
        }
        String period = "FINANCIAL_YEAR".equals(series.reset()) ? BusinessCalendar.financialYearKey(businessDate, fyStartMonth) : "ALL";
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        jdbc.sql("INSERT IGNORE INTO document_counter (series_id, period_key, next_value, updated_at) VALUES (:id, :period, 1, :now)")
                .param("id", series.id()).param("period", period).param("now", Timestamp.from(now)).update();
        long value = jdbc.sql("SELECT next_value FROM document_counter WHERE series_id = :id AND period_key = :period FOR UPDATE")
                .param("id", series.id()).param("period", period).query(Long.class).single();
        jdbc.sql("UPDATE document_counter SET next_value = next_value + 1, updated_at = :now WHERE series_id = :id AND period_key = :period")
                .param("id", series.id()).param("period", period).param("now", Timestamp.from(now)).update();
        return format(series.pattern(), documentType, locationCode, BusinessCalendar.financialYearKey(businessDate, fyStartMonth), value);
    }

    static String format(String pattern, String type, String locationCode, String fy, long value) {
        String text = pattern.replace("{TYPE}", type).replace("{LOC}", locationCode == null ? "" : locationCode).replace("{FY}", fy);
        Matcher matcher = SEQ.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            int width = matcher.group(1) == null ? 1 : Integer.parseInt(matcher.group(1));
            String digits = Long.toString(value);
            String padded = digits.length() >= width ? digits : "0".repeat(width - digits.length()) + digits;
            matcher.appendReplacement(out, Matcher.quoteReplacement(padded));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private record Series(byte[] id, String pattern, String reset) {
    }

    private Series findSeries(String documentType, UUID locationId) {
        return jdbc.sql("""
                SELECT id, format_pattern, reset_policy FROM document_series
                WHERE document_type = :type AND is_active AND (scope_location_id = :location OR scope_location_id IS NULL)
                ORDER BY scope_location_id IS NULL, created_at LIMIT 1
                """)
                .param("type", documentType)
                .param("location", locationId == null ? null : UuidBytes.toBytes(locationId))
                .query((rs, n) -> new Series(rs.getBytes(1), rs.getString(2), rs.getString(3)))
                .optional().orElse(null);
    }

    /** Race-safe: the id is derived from type and location, so concurrent creators insert the same row once. */
    private void createDefaultSeries(String documentType, UUID locationId) {
        UUID id = UUID.nameUUIDFromBytes(("document-series:" + documentType + ":" + locationId).getBytes(StandardCharsets.UTF_8));
        Timestamp now = Timestamp.from(clock.instant().truncatedTo(ChronoUnit.MICROS));
        jdbc.sql("""
                INSERT IGNORE INTO document_series (id, document_type, scope_location_id, format_pattern, reset_policy,
                    is_active, created_at, created_by, updated_at, updated_by, version)
                VALUES (:id, :type, :location, :pattern, 'FINANCIAL_YEAR', TRUE, :now, :actor, :now, :actor, 0)
                """)
                .param("id", UuidBytes.toBytes(id)).param("type", documentType)
                .param("location", locationId == null ? null : UuidBytes.toBytes(locationId))
                .param("pattern", defaultPattern).param("now", now).param("actor", UuidBytes.toBytes(SYSTEM_ACTOR))
                .update();
    }
}
