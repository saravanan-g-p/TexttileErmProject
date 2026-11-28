package com.saravanan.erp.financereporting;

import com.saravanan.erp.platform.security.DefaultDenySecurityConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Finance and reporting: vendor and customer sub-ledgers, neutral vouchers and export batches, and reporting projections built from events. */
@SpringBootApplication
@Import(DefaultDenySecurityConfiguration.class)
public class FinanceReportingServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinanceReportingServiceApplication.class, args);
    }
}
