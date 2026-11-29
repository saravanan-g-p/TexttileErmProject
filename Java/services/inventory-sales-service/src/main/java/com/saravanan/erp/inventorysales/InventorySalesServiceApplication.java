package com.saravanan.erp.inventorysales;

import com.saravanan.erp.platform.events.EventsConfiguration;
import com.saravanan.erp.platform.persistence.PlatformPersistenceConfiguration;
import com.saravanan.erp.platform.security.ResourceServerSecurityConfiguration;
import com.saravanan.erp.platform.web.PlatformApiConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Inventory and sales: the stock ledger, stock units, transfers, walk-in POS, customers and returns. The only writer of stock. */
@SpringBootApplication
@Import({ResourceServerSecurityConfiguration.class, PlatformApiConfiguration.class, PlatformPersistenceConfiguration.class,
        EventsConfiguration.class})
public class InventorySalesServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(InventorySalesServiceApplication.class, args);
    }
}
