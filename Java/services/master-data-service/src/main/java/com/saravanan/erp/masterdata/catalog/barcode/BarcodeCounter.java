package com.saravanan.erp.masterdata.catalog.barcode;

import com.saravanan.erp.platform.web.ApiException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hands out the next number for issued variant barcodes from {@code barcode_counter}. The row is locked
 * until the caller's transaction ends, so numbers are never handed out twice, and a rolled-back issue
 * releases its number. Issues are serialised per prefix, which is fine at the rate labels are printed.
 *
 * <p>This is a separate table rather than a {@code document_series} row because document numbering is
 * still open on invoice rules, and barcode numbers have no period or format to configure.
 */
@Component
public class BarcodeCounter {

    public static final String EXHAUSTED = "BARCODE_RANGE_EXHAUSTED";

    private final JdbcClient jdbc;
    private final Clock clock;

    public BarcodeCounter(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long next(String prefix) {
        long value = jdbc.sql("SELECT next_value FROM barcode_counter WHERE prefix = :prefix FOR UPDATE")
                .param("prefix", prefix)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("No barcode counter for prefix " + prefix));
        if (value >= Ean13.MAX_COUNTER) {
            throw ApiException.conflict(EXHAUSTED, "No more barcodes can be issued with prefix " + prefix);
        }
        jdbc.sql("UPDATE barcode_counter SET next_value = :next, updated_at = :now WHERE prefix = :prefix")
                .param("next", value + 1)
                .param("now", Timestamp.from(clock.instant().truncatedTo(ChronoUnit.MICROS)))
                .param("prefix", prefix)
                .update();
        return value;
    }
}
