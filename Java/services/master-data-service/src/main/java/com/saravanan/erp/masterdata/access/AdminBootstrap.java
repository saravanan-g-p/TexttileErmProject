package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.masterdata.access.AccessStore.UserRow;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.id.UuidBytes;
import com.saravanan.erp.platform.id.UuidV7;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the first {@code admin} user, with the administrator role and every location, when the user table
 * is empty and {@code erp.auth.bootstrap-admin-password} is set. The password must be changed at the first
 * sign-in. Does nothing once any user exists, so the property can stay set safely.
 */
@Component
class AdminBootstrap implements ApplicationRunner {

    static final UUID ADMIN_ROLE_ID = UUID.fromString("019ac9a0-0000-7000-8000-000000000101");

    private static final Logger LOG = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AccessStore store;
    private final PasswordEncoder passwords;
    private final AuthProperties properties;
    private final AuditWriter audit;
    private final TransactionTemplate transactions;
    private final Clock clock;

    AdminBootstrap(AccessStore store, PasswordEncoder passwords, AuthProperties properties, AuditWriter audit,
                   PlatformTransactionManager transactionManager, Clock clock) {
        this.store = store;
        this.passwords = passwords;
        this.properties = properties;
        this.audit = audit;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        String password = properties.bootstrapAdminPassword();
        if (password == null || password.isBlank() || store.countUsers() > 0) {
            return;
        }
        PasswordPolicy.check(password, "admin");
        transactions.executeWithoutResult(status -> {
            if (store.countUsers() > 0) {
                return;
            }
            Instant now = clock.instant();
            UUID id = UuidV7.generate();
            store.insertUser(new UserRow(id, "admin", "Administrator", passwords.encode(password), true, true, null, 0, null,
                    null, true, now, now, 0), UuidBytes.NIL);
            store.replaceUserRoles(id, List.of(ADMIN_ROLE_ID));
            audit.record(AuditEntry.of("app_user", id, "CREATE", UuidBytes.NIL, Map.of("username", "admin", "bootstrap", true), "bootstrap"));
        });
        LOG.info("Created the first user 'admin'. Sign in and change the password.");
    }
}
