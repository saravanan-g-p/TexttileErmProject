package com.saravanan.erp.financereporting.sales;

import static com.saravanan.erp.financereporting.readmodel.FinanceReadModelHandlers.handler;

import com.saravanan.erp.financereporting.support.FinanceProperties;
import com.saravanan.erp.financereporting.voucher.Vouchers;
import com.saravanan.erp.financereporting.voucher.Vouchers.Line;
import com.saravanan.erp.platform.events.EventHandler;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds the sales register, the receipts by payment method, the closed days and the production register from
 * the inventory-sales events, with a voucher for each sales document. Payments in the events are the amounts
 * tendered; the change given is taken out of cash, so receipts always add up to the bill total.
 */
@Configuration
public class SalesHandlers {

    public record Payment(String methodCode, BigDecimal amount, String reference) {
    }

    public record BillFinalized(UUID billId, String number, UUID locationId, LocalDate businessDate, UUID customerId, BigDecimal grossAmount,
                                BigDecimal discountAmount, BigDecimal roundOff, BigDecimal total, BigDecimal costValue, List<Payment> payments) {
    }

    public record BillCancelled(UUID billId, String number, UUID locationId, LocalDate businessDate, BigDecimal total, List<Payment> payments) {
    }

    public record ReturnPosted(UUID returnId, String number, UUID billId, UUID locationId, LocalDate businessDate, String refundMode,
                               BigDecimal amount, BigDecimal costValue, UUID creditNoteId) {
    }

    public record DayClosed(UUID locationId, LocalDate businessDate, long billCount, BigDecimal netSales, BigDecimal returns,
                            BigDecimal cashInHand, Instant closedAt) {
    }

    public record OrderCompleted(UUID orderId, String number, UUID locationId, UUID outputVariantId, BigDecimal quantity,
                                 BigDecimal materialCost, BigDecimal labourCost, BigDecimal unitCost, LocalDate businessDate) {
    }

    private static final String CASH = "CASH";

    @Bean
    EventHandler financeBillHandler(DataSource dataSource, ObjectMapper json, Clock clock, Vouchers vouchers, FinanceProperties properties) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("sales.bill.finalized", "FinanceBillHandler", event -> {
            BillFinalized b = event.dataAs(json, BillFinalized.class);
            List<Payment> receipts = netOfChange(b.payments(), b.total());
            UUID registerId = register(jdbc, clock, "BILL", b.billId(), b.billId(), b.number(), b.locationId(), b.businessDate(), b.customerId(),
                    b.grossAmount(), b.discountAmount(), b.roundOff(), b.total(), b.costValue(), null);
            if (registerId == null) {
                return;
            }
            receipts(jdbc, registerId, b.locationId(), b.businessDate(), receipts, BigDecimal.ONE);
            List<Line> lines = new ArrayList<>();
            for (Payment p : receipts) {
                lines.add(Line.debit(properties.methodLedger(p.methodCode()), null, p.amount()));
            }
            lines.add(Line.credit(properties.ledger("sales"), null, b.total().subtract(b.roundOff())));
            lines.add(Line.credit(properties.ledger("round-off"), null, b.roundOff()));
            vouchers.write(Vouchers.Type.SALES, b.businessDate(), b.locationId(), b.billId(), b.number(), null, "Sales bill " + b.number(), lines);
        });
    }

    @Bean
    EventHandler financeBillCancelHandler(DataSource dataSource, ObjectMapper json, Clock clock, Vouchers vouchers, FinanceProperties properties) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("sales.bill.cancelled", "FinanceBillCancelHandler", event -> {
            BillCancelled c = event.dataAs(json, BillCancelled.class);
            record Original(BigDecimal gross, BigDecimal discount, BigDecimal roundOff, BigDecimal cost, UUID customer) {
            }
            Original o = jdbc.sql("""
                    SELECT gross_amount, discount_amount, round_off, cost_value, customer_id FROM sales_register
                    WHERE doc_type = 'BILL' AND source_id = :id
                    """).param("id", Sql.id(c.billId()))
                    .query((rs, n) -> new Original(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                            Sql.uuid(rs, "customer_id"))).optional()
                    .orElseThrow(() -> new IllegalStateException("Bill " + c.number() + " is not in the sales register yet; retry later"));
            List<Payment> receipts = netOfChange(c.payments(), c.total());
            UUID registerId = register(jdbc, clock, "BILL_CANCEL", c.billId(), c.billId(), c.number(), c.locationId(), c.businessDate(),
                    o.customer(), o.gross().negate(), o.discount().negate(), o.roundOff().negate(), c.total().negate(), o.cost().negate(), null);
            if (registerId == null) {
                return;
            }
            receipts(jdbc, registerId, c.locationId(), c.businessDate(), receipts, BigDecimal.ONE.negate());
            List<Line> lines = vouchers.reversalOf(Vouchers.Type.SALES, c.billId());
            vouchers.write(Vouchers.Type.SALES_CANCEL, c.businessDate(), c.locationId(), c.billId(), c.number(), null,
                    "Cancelled bill " + c.number(), lines);
        });
    }

    @Bean
    EventHandler financeSalesReturnHandler(DataSource dataSource, ObjectMapper json, Clock clock, Vouchers vouchers, FinanceProperties properties) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("sales.return.posted", "FinanceSalesReturnHandler", event -> {
            ReturnPosted r = event.dataAs(json, ReturnPosted.class);
            UUID customer = jdbc.sql("SELECT customer_id FROM sales_register WHERE doc_type = 'BILL' AND source_id = :id")
                    .param("id", Sql.id(r.billId())).query((rs, n) -> Sql.uuid(rs, "customer_id")).optional().orElse(null);
            UUID registerId = register(jdbc, clock, "SALES_RETURN", r.returnId(), r.billId(), r.number(), r.locationId(), r.businessDate(),
                    customer, r.amount().negate(), BigDecimal.ZERO, BigDecimal.ZERO, r.amount().negate(), r.costValue().negate(), r.refundMode());
            if (registerId == null) {
                return;
            }
            if (CASH.equals(r.refundMode())) {
                receipts(jdbc, registerId, r.locationId(), r.businessDate(), List.of(new Payment(CASH, r.amount(), null)), BigDecimal.ONE.negate());
            }
            String refundLedger = CASH.equals(r.refundMode()) ? properties.methodLedger(CASH) : properties.ledger("credit-notes");
            vouchers.write(Vouchers.Type.SALES_RETURN, r.businessDate(), r.locationId(), r.returnId(), r.number(), null,
                    "Sales return " + r.number() + " refunded by " + r.refundMode(), List.of(
                            Line.debit(properties.ledger("sales-returns"), null, r.amount()),
                            Line.credit(refundLedger, null, r.amount())));
        });
    }

    @Bean
    EventHandler financeDayCloseHandler(DataSource dataSource, ObjectMapper json) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("sales.day.closed", "FinanceDayCloseHandler", event -> {
            DayClosed d = event.dataAs(json, DayClosed.class);
            jdbc.sql("""
                    INSERT IGNORE INTO sales_day_close (location_id, business_date, bill_count, net_sales, returns_amount, cash_in_hand, summary,
                        closed_at)
                    VALUES (:location, :date, :bills, :net, :returns, :cash, CAST(:summary AS JSON), :closed)
                    """).param("location", Sql.id(d.locationId())).param("date", Sql.date(d.businessDate())).param("bills", d.billCount())
                    .param("net", d.netSales()).param("returns", d.returns()).param("cash", d.cashInHand())
                    .param("summary", event.data().toString()).param("closed", Sql.ts(d.closedAt())).update();
        });
    }

    @Bean
    EventHandler financeProductionHandler(DataSource dataSource, ObjectMapper json, Clock clock) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return handler("mfg.order.completed", "FinanceProductionHandler", event -> {
            OrderCompleted o = event.dataAs(json, OrderCompleted.class);
            jdbc.sql("""
                    INSERT IGNORE INTO production_register (id, number, location_id, business_date, output_variant_id, quantity, material_cost,
                        labour_cost, unit_cost, created_at)
                    VALUES (:id, :number, :location, :date, :variant, :qty, :material, :labour, :unit, :now)
                    """).param("id", Sql.id(o.orderId())).param("number", o.number()).param("location", Sql.id(o.locationId()))
                    .param("date", Sql.date(o.businessDate())).param("variant", Sql.id(o.outputVariantId())).param("qty", o.quantity())
                    .param("material", o.materialCost()).param("labour", o.labourCost()).param("unit", o.unitCost())
                    .param("now", Sql.ts(clock.instant())).update();
        });
    }

    /** Tendered payments less the change, which only cash can carry. */
    static List<Payment> netOfChange(List<Payment> tendered, BigDecimal total) {
        List<Payment> payments = tendered == null ? List.of() : tendered;
        BigDecimal paid = payments.stream().map(Payment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal change = paid.subtract(total).max(BigDecimal.ZERO);
        List<Payment> out = new ArrayList<>();
        for (Payment p : payments) {
            BigDecimal amount = p.amount();
            if (change.signum() > 0 && CASH.equals(p.methodCode())) {
                BigDecimal taken = change.min(amount);
                amount = amount.subtract(taken);
                change = change.subtract(taken);
            }
            if (amount.signum() > 0) {
                out.add(new Payment(p.methodCode(), amount, p.reference()));
            }
        }
        return out;
    }

    /** Inserts a register row. Returns its id, or null when the document is already registered. */
    private static UUID register(JdbcClient jdbc, Clock clock, String type, UUID sourceId, UUID billId, String number, UUID locationId,
                                 LocalDate date, UUID customerId, BigDecimal gross, BigDecimal discount, BigDecimal roundOff, BigDecimal net,
                                 BigDecimal cost, String refundMode) {
        UUID id = UuidV7.generate();
        int inserted = jdbc.sql("""
                INSERT IGNORE INTO sales_register (id, doc_type, source_id, bill_id, number, location_id, business_date, customer_id, gross_amount,
                    discount_amount, round_off, net_amount, cost_value, refund_mode, created_at)
                VALUES (:id, :type, :source, :bill, :number, :location, :date, :customer, :gross, :discount, :round, :net, :cost, :refund, :now)
                """).param("id", Sql.id(id)).param("type", type).param("source", Sql.id(sourceId)).param("bill", Sql.id(billId))
                .param("number", number).param("location", Sql.id(locationId)).param("date", Sql.date(date)).param("customer", Sql.id(customerId))
                .param("gross", gross).param("discount", discount).param("round", roundOff).param("net", net)
                .param("cost", cost == null ? BigDecimal.ZERO : cost).param("refund", refundMode).param("now", Sql.ts(clock.instant())).update();
        return inserted == 0 ? null : id;
    }

    private static void receipts(JdbcClient jdbc, UUID registerId, UUID locationId, LocalDate date, List<Payment> payments, BigDecimal sign) {
        int lineNo = 1;
        for (Payment p : payments) {
            jdbc.sql("""
                    INSERT INTO sales_receipt (id, register_id, line_no, location_id, business_date, method_code, reference, amount)
                    VALUES (:id, :register, :no, :location, :date, :method, :reference, :amount)
                    """).param("id", Sql.id(UuidV7.generate())).param("register", Sql.id(registerId)).param("no", lineNo++)
                    .param("location", Sql.id(locationId)).param("date", Sql.date(date)).param("method", p.methodCode())
                    .param("reference", p.reference()).param("amount", p.amount().multiply(sign)).update();
        }
    }
}
