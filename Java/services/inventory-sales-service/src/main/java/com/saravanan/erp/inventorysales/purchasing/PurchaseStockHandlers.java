package com.saravanan.erp.inventorysales.purchasing;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.readmodel.ReadModels.Variant;
import com.saravanan.erp.inventorysales.stock.Movement;
import com.saravanan.erp.inventorysales.stock.MovementType;
import com.saravanan.erp.inventorysales.stock.Posting;
import com.saravanan.erp.inventorysales.stock.StockPosting;
import com.saravanan.erp.inventorysales.stock.StockUnits;
import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.events.EventHandler;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/**
 * Stock side of purchasing. On {@code purchase.grn.posted.v1} accepted goods are received into the site at
 * landed cost and rejected goods into its QUARANTINE location at the purchase price (H8); every roll, piece
 * and lot gets a stock unit with a label. On {@code purchase.return.posted.v1} returned goods leave
 * QUARANTINE. The event dispatcher applies each event once.
 */
@Configuration
public class PurchaseStockHandlers {

    public static final String GRN = "GRN";
    public static final String PURCHASE_RETURN = "PURCHASE_RETURN";

    public record UnitPosted(UUID unitRef, BigDecimal quantity, String lotNumber, boolean accepted) {
    }

    public record GrnLine(UUID grnLineId, UUID variantId, BigDecimal acceptedQuantity, BigDecimal rejectedQuantity, BigDecimal unitPrice,
                          BigDecimal landedUnitCost, List<UnitPosted> units) {
    }

    public record GrnPosted(UUID grnId, String number, UUID vendorId, UUID siteId, LocalDate businessDate, UUID postedBy,
                            List<GrnLine> lines) {
    }

    public record ReturnLine(UUID variantId, UUID grnUnitRef, BigDecimal quantity, BigDecimal unitPrice) {
    }

    public record ReturnPosted(UUID returnId, String number, UUID grnId, UUID siteId, LocalDate businessDate, UUID postedBy,
                               List<ReturnLine> lines) {
    }

    @Bean
    EventHandler grnPostedHandler(ObjectMapper json, ReadModels readModels, StockPosting posting, StockUnits units) {
        return handler("purchase.grn.posted", "InventoryGrnPostedHandler", event -> {
            GrnPosted grn = event.dataAs(json, GrnPosted.class);
            UUID quarantine = readModels.subLocation(grn.siteId(), "QUARANTINE").id();
            List<Movement> movements = new ArrayList<>();
            for (GrnLine line : grn.lines()) {
                Variant variant = readModels.variant(line.variantId());
                if (variant.tracked()) {
                    for (UnitPosted unit : line.units()) {
                        BigDecimal cost = unit.accepted() ? line.landedUnitCost() : line.unitPrice();
                        UUID unitId = units.create(variant, null, unit.lotNumber(), unit.quantity(), cost, GRN, grn.grnId(), unit.unitRef()).id();
                        movements.add(new Movement(unit.accepted() ? MovementType.GRN_RECEIPT : MovementType.QC_REJECT,
                                unit.accepted() ? grn.siteId() : quarantine, variant.id(), unitId, unit.quantity(), cost));
                    }
                } else {
                    if (line.acceptedQuantity().signum() > 0) {
                        movements.add(new Movement(MovementType.GRN_RECEIPT, grn.siteId(), variant.id(), null, line.acceptedQuantity(),
                                line.landedUnitCost()));
                    }
                    if (line.rejectedQuantity().signum() > 0) {
                        movements.add(new Movement(MovementType.QC_REJECT, quarantine, variant.id(), null, line.rejectedQuantity(),
                                line.unitPrice()));
                    }
                }
            }
            if (!movements.isEmpty()) {
                posting.post(new Posting(GRN, grn.grnId(), grn.number(), grn.businessDate(), null, grn.postedBy(), movements));
            }
        });
    }

    @Bean
    EventHandler purchaseReturnPostedHandler(ObjectMapper json, ReadModels readModels, StockPosting posting, StockUnits units) {
        return handler("purchase.return.posted", "InventoryPurchaseReturnHandler", event -> {
            ReturnPosted ret = event.dataAs(json, ReturnPosted.class);
            UUID quarantine = readModels.subLocation(ret.siteId(), "QUARANTINE").id();
            List<Movement> movements = new ArrayList<>();
            for (ReturnLine line : ret.lines()) {
                UUID unitId = null;
                if (line.grnUnitRef() != null) {
                    unitId = units.bySourceRef(GRN, line.grnUnitRef())
                            .orElseThrow(() -> new IllegalStateException("No stock unit for GRN unit " + line.grnUnitRef())).id();
                }
                movements.add(Movement.of(MovementType.PURCHASE_RETURN, quarantine, line.variantId(), unitId, line.quantity()));
            }
            posting.post(new Posting(PURCHASE_RETURN, ret.returnId(), ret.number(), ret.businessDate(), null, ret.postedBy(), movements));
        });
    }

    static EventHandler handler(String type, String consumer, Consumer<EventEnvelope> apply) {
        return new EventHandler() {
            @Override
            public String eventType() {
                return type;
            }

            @Override
            public int eventVersion() {
                return 1;
            }

            @Override
            public void handle(EventEnvelope event) {
                apply.accept(event);
            }

            @Override
            public String consumerName() {
                return consumer;
            }
        };
    }
}
