package com.saravanan.erp.purchase;

import com.saravanan.erp.platform.security.DefaultDenySecurityConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Purchasing: purchase orders and revisions, goods receipts, QC, landed cost, invoices and three-way match, returns, debit notes and cost adjustment requests. */
@SpringBootApplication
@Import(DefaultDenySecurityConfiguration.class)
public class PurchaseServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PurchaseServiceApplication.class, args);
    }
}
