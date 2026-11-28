package com.saravanan.erp.masterdata;

import com.saravanan.erp.platform.security.DefaultDenySecurityConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Master data: organisation (legal entities, locations, access, policies) and catalog (products, prices, tax rules, vendors) as separate internal modules (decision A1). */
@SpringBootApplication
@Import(DefaultDenySecurityConfiguration.class)
public class MasterDataServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MasterDataServiceApplication.class, args);
    }
}
