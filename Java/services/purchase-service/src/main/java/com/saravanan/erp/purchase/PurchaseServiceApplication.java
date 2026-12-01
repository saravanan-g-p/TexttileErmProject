package com.saravanan.erp.purchase;

import com.saravanan.erp.platform.events.EventsConfiguration;
import com.saravanan.erp.platform.persistence.PlatformPersistenceConfiguration;
import com.saravanan.erp.platform.security.ResourceServerSecurityConfiguration;
import com.saravanan.erp.platform.web.PlatformApiConfiguration;
import org.springframework.boot.SpringApplication;
import com.saravanan.erp.purchase.support.PurchaseProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;

/** Purchasing: purchase orders and revisions, goods receipts, QC, landed cost, invoices and three-way match, returns, debit notes and cost adjustment requests. */
@SpringBootApplication
@EnableConfigurationProperties(PurchaseProperties.class)
@Import({ResourceServerSecurityConfiguration.class, PlatformApiConfiguration.class, PlatformPersistenceConfiguration.class,
        EventsConfiguration.class})
public class PurchaseServiceApplication extends SpringBootServletInitializer {

    /** Entry point when the WAR is deployed to an external Tomcat. */
    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder builder) {
        return builder.sources(PurchaseServiceApplication.class);
    }

    public static void main(String[] args) {
        SpringApplication.run(PurchaseServiceApplication.class, args);
    }
}
