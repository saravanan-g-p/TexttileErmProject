package com.saravanan.erp.inventorysales;

import com.saravanan.erp.platform.events.EventsConfiguration;
import com.saravanan.erp.platform.persistence.PlatformPersistenceConfiguration;
import com.saravanan.erp.platform.security.ResourceServerSecurityConfiguration;
import com.saravanan.erp.platform.web.PlatformApiConfiguration;
import org.springframework.boot.SpringApplication;
import com.saravanan.erp.inventorysales.pos.PosProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;

/** Inventory and sales: the stock ledger, stock units, transfers, walk-in POS, customers and returns. The only writer of stock. */
@SpringBootApplication
@EnableConfigurationProperties(PosProperties.class)
@Import({ResourceServerSecurityConfiguration.class, PlatformApiConfiguration.class, PlatformPersistenceConfiguration.class,
        EventsConfiguration.class})
public class InventorySalesServiceApplication extends SpringBootServletInitializer {

    /** Entry point when the WAR is deployed to an external Tomcat. */
    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder builder) {
        return builder.sources(InventorySalesServiceApplication.class);
    }

    public static void main(String[] args) {
        SpringApplication.run(InventorySalesServiceApplication.class, args);
    }
}
