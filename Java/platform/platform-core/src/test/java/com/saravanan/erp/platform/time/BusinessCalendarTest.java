package com.saravanan.erp.platform.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BusinessCalendarTest {

    @Test
    void billJustBeforeMidnightIstBelongsToThatIstDay() {
        // 23:58 IST on 5 Dec is 18:28 UTC on 5 Dec.
        assertThat(BusinessCalendar.businessDate(Instant.parse("2026-12-05T18:28:00Z")))
                .isEqualTo(LocalDate.of(2026, 12, 5));
    }

    @Test
    void earlyMorningIstIsTheNextDayEvenThoughUtcIsStillTheDayBefore() {
        // 00:10 IST on 6 Dec is 18:40 UTC on 5 Dec.
        assertThat(BusinessCalendar.businessDate(Instant.parse("2026-12-05T18:40:00Z")))
                .isEqualTo(LocalDate.of(2026, 12, 6));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-04-01, APRIL, 2026-27",
            "2027-03-31, APRIL, 2026-27",
            "2026-03-31, APRIL, 2025-26",
            "2099-06-15, APRIL, 2099-00",
            "2026-01-01, JANUARY, 2026",
            "2026-12-31, JANUARY, 2026",
            "2026-06-30, JULY, 2025-26",
            "2026-07-01, JULY, 2026-27"
    })
    void financialYearKeyFollowsTheLegalEntityStartMonth(LocalDate date, Month startMonth, String expected) {
        assertThat(BusinessCalendar.financialYearKey(date, startMonth)).isEqualTo(expected);
    }
}
