package com.saravanan.erp.financereporting;

import com.saravanan.erp.platform.events.EventsConfiguration;
import com.saravanan.erp.platform.persistence.PlatformPersistenceConfiguration;
import com.saravanan.erp.platform.security.ResourceServerSecurityConfiguration;
import com.saravanan.erp.platform.web.PlatformApiConfiguration;
import org.springframework.boot.SpringApplication;
import com.saravanan.erp.financereporting.support.FinanceProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;

/** Finance and reporting: vendor and customer sub-ledgers, neutral vouchers and export batches, and reporting projections built from events. */
@SpringBootApplication
@EnableConfigurationProperties(FinanceProperties.class)
@Import({ResourceServerSecurityConfiguration.class, PlatformApiConfiguration.class, PlatformPersistenceConfiguration.class,
        EventsConfiguration.class})
public class FinanceReportingServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinanceReportingServiceApplication.class, args);
    }
}
