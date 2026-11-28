package com.saravanan.erp.platform.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Business-date rules from the data design (Phase 3, Section 1): timestamps are stored in UTC, while the
 * business date used for day-end, financial year and reports is the date in India Standard Time.
 *
 * <p>The financial-year start month is a property of the legal entity ({@code legal_entity.fy_start_month}),
 * so it is passed in rather than assumed.
 */
public final class BusinessCalendar {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private BusinessCalendar() {
    }

    /** The IST calendar date on which the instant falls. A bill at 23:58 IST belongs to that day. */
    public static LocalDate businessDate(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        return LocalDate.ofInstant(instant, BUSINESS_ZONE);
    }

    /** The calendar year in which the financial year containing {@code date} starts. */
    public static int financialYearStart(LocalDate date, Month fyStartMonth) {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(fyStartMonth, "fyStartMonth");
        return date.getMonthValue() >= fyStartMonth.getValue() ? date.getYear() : date.getYear() - 1;
    }

    /**
     * The financial-year label used as a document counter period key, for example {@code 2026-27} for an
     * April start. A January start gives a single calendar year, labelled {@code 2026}.
     */
    public static String financialYearKey(LocalDate date, Month fyStartMonth) {
        int start = financialYearStart(date, fyStartMonth);
        if (fyStartMonth == Month.JANUARY) {
            return Integer.toString(start);
        }
        int endTwoDigits = (start + 1) % 100;
        return start + "-" + (endTwoDigits < 10 ? "0" : "") + endTwoDigits;
    }
}
