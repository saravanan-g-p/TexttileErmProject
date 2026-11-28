package com.saravanan.erp.financereporting.support;

import com.saravanan.erp.platform.time.BusinessCalendar;
import com.saravanan.erp.platform.web.ApiException;
import java.time.Clock;
import java.time.LocalDate;

/** A report period: defaults to the current month to date, and spans at most a year so a query stays bounded. */
public record DateRange(LocalDate from, LocalDate to) {

    public static final String RANGE_INVALID = "DATE_RANGE_INVALID";

    public static DateRange of(LocalDate from, LocalDate to, Clock clock) {
        LocalDate today = BusinessCalendar.businessDate(clock.instant());
        LocalDate end = to != null ? to : today;
        LocalDate start = from != null ? from : end.withDayOfMonth(1);
        if (end.isBefore(start)) {
            throw ApiException.unprocessable(RANGE_INVALID, "The period ends before it starts");
        }
        if (start.plusDays(366).isBefore(end)) {
            throw ApiException.unprocessable(RANGE_INVALID, "A period can span at most one year");
        }
        return new DateRange(start, end);
    }
}
