package com.saravanan.erp.financereporting.voucher;

import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes neutral double-entry vouchers (Phase 3, Section 6.10). Each business document gets one voucher whose
 * debits equal its credits; zero lines are dropped. A document that already has its voucher is left alone, so
 * replaying an event never doubles a voucher. <b>[PENDING-P4]</b> The ledger codes come from configuration.
 */
@Component
public class Vouchers {

    public enum Type { PURCHASE, DEBIT_NOTE, PAYMENT, PAYMENT_REVERSAL, SALES, SALES_CANCEL, SALES_RETURN }

    public record Line(String ledgerCode, String partyCode, BigDecimal debit, BigDecimal credit) {

        public static Line debit(String ledger, String party, BigDecimal amount) {
            return amount.signum() >= 0 ? new Line(ledger, party, amount, BigDecimal.ZERO) : new Line(ledger, party, BigDecimal.ZERO, amount.negate());
        }

        public static Line credit(String ledger, String party, BigDecimal amount) {
            return amount.signum() >= 0 ? new Line(ledger, party, BigDecimal.ZERO, amount) : new Line(ledger, party, amount.negate(), BigDecimal.ZERO);
        }

        Line reversed() {
            return new Line(ledgerCode, partyCode, credit, debit);
        }
    }

    private final JdbcClient jdbc;
    private final Clock clock;

    public Vouchers(DataSource dataSource, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.clock = clock;
    }

    /** Writes the voucher for a document. Returns false when the document already has one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean write(Type type, LocalDate date, UUID locationId, UUID sourceId, String sourceNumber, String partyCode, String narration,
                         List<Line> lines) {
        List<Line> kept = merge(lines);
        BigDecimal debits = kept.stream().map(Line::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credits = kept.stream().map(Line::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (debits.compareTo(credits) != 0) {
            throw new IllegalStateException("Voucher for " + sourceNumber + " does not balance: debit " + debits + ", credit " + credits);
        }
        if (kept.isEmpty()) {
            return false;
        }
        UUID id = UuidV7.generate();
        int inserted = jdbc.sql("""
                INSERT IGNORE INTO voucher (id, voucher_type, voucher_date, location_id, source_id, source_number, party_code, narration, amount,
                    created_at)
                VALUES (:id, :type, :date, :location, :source, :number, :party, :narration, :amount, :now)
                """).param("id", Sql.id(id)).param("type", type.name()).param("date", Sql.date(date)).param("location", Sql.id(locationId))
                .param("source", Sql.id(sourceId)).param("number", sourceNumber).param("party", partyCode)
                .param("narration", narration.length() > 300 ? narration.substring(0, 300) : narration).param("amount", debits)
                .param("now", Sql.ts(clock.instant())).update();
        if (inserted == 0) {
            return false;
        }
        int lineNo = 1;
        for (Line line : kept) {
            jdbc.sql("""
                    INSERT INTO voucher_line (voucher_id, line_no, ledger_code, party_code, debit, credit)
                    VALUES (:id, :no, :ledger, :party, :debit, :credit)
                    """).param("id", Sql.id(id)).param("no", lineNo++).param("ledger", line.ledgerCode()).param("party", line.partyCode())
                    .param("debit", line.debit()).param("credit", line.credit()).update();
        }
        return true;
    }

    /** The lines of a document's voucher with debit and credit swapped, for a reversal; empty when it has none. */
    public List<Line> reversalOf(Type type, UUID sourceId) {
        return jdbc.sql("""
                SELECT l.ledger_code, l.party_code, l.debit, l.credit FROM voucher v JOIN voucher_line l ON l.voucher_id = v.id
                WHERE v.voucher_type = :type AND v.source_id = :source ORDER BY l.line_no
                """).param("type", type.name()).param("source", Sql.id(sourceId))
                .query((rs, n) -> new Line(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4)).reversed()).list();
    }

    /** Nets lines on the same ledger and party, drops zero lines, and keeps the first-seen order. */
    private static List<Line> merge(List<Line> lines) {
        List<Line> out = new ArrayList<>();
        for (Line line : lines) {
            BigDecimal net = line.debit().subtract(line.credit());
            int at = -1;
            for (int i = 0; i < out.size(); i++) {
                Line seen = out.get(i);
                if (seen.ledgerCode().equals(line.ledgerCode()) && java.util.Objects.equals(seen.partyCode(), line.partyCode())) {
                    at = i;
                    break;
                }
            }
            if (at >= 0) {
                Line seen = out.get(at);
                net = net.add(seen.debit().subtract(seen.credit()));
                out.set(at, Line.debit(line.ledgerCode(), line.partyCode(), net));
            } else {
                out.add(Line.debit(line.ledgerCode(), line.partyCode(), net));
            }
        }
        out.removeIf(l -> l.debit().signum() == 0 && l.credit().signum() == 0);
        return out;
    }
}
