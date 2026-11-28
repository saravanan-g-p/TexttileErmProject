package com.saravanan.erp.platform.persistence;

import com.saravanan.erp.platform.id.UuidBytes;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Column conversions for {@code JdbcClient} code: BINARY(16) ids, UTC DATETIME(6) and DATE values, LIKE prefixes. */
public final class Sql {

    private Sql() {
    }

    public static byte[] id(UUID id) {
        return id == null ? null : UuidBytes.toBytes(id);
    }

    public static List<byte[]> ids(Collection<UUID> ids) {
        return ids.stream().map(UuidBytes::toBytes).toList();
    }

    public static UUID uuid(ResultSet rs, String column) throws SQLException {
        byte[] value = rs.getBytes(column);
        return value == null ? null : UuidBytes.fromBytes(value);
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public static LocalDate date(ResultSet rs, String column) throws SQLException {
        Date value = rs.getDate(column);
        return value == null ? null : value.toLocalDate();
    }

    public static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        return rs.getBigDecimal(column);
    }

    public static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant.truncatedTo(ChronoUnit.MICROS));
    }

    public static Date date(LocalDate date) {
        return date == null ? null : Date.valueOf(date);
    }

    /** A LIKE prefix with the wildcards in {@code text} taken literally. */
    public static String prefix(String text) {
        return text.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** A LIKE substring match with the wildcards in {@code text} taken literally. */
    public static String contains(String text) {
        return "%" + prefix(text);
    }
}
