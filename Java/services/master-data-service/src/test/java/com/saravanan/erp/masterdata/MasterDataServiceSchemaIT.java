package com.saravanan.erp.masterdata;

import com.saravanan.erp.platform.test.AbstractServiceSchemaIT;
import com.saravanan.erp.platform.test.ServiceDatabase;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MasterDataServiceSchemaIT extends AbstractServiceSchemaIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "master_data");
    }

    @Override
    protected String schema() {
        return "master_data";
    }
}
