package com.saravanan.erp.purchase;

import com.saravanan.erp.platform.test.AbstractServiceSchemaIT;
import com.saravanan.erp.platform.test.ServiceDatabase;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PurchaseServiceSchemaIT extends AbstractServiceSchemaIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "purchase");
    }

    @Override
    protected String schema() {
        return "purchase";
    }
}
