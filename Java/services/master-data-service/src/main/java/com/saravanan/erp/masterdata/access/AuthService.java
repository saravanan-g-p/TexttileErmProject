package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.masterdata.access.AccessDtos.LoginResponse;
import com.saravanan.erp.masterdata.access.AccessDtos.SessionUser;
import com.saravanan.erp.masterdata.access.AccessStore.UserRow;
import com.saravanan.erp.platform.audit.AuditEntry;
import com.saravanan.erp.platform.audit.AuditWriter;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.CorrelationId;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sign-in with username and password. Unknown users and wrong passwords get the same answer and take the
 * same time (a dummy hash is checked), so the response does not reveal which usernames exist. After
 * {@code maxFailedAttempts} wrong passwords the account is locked for {@code lockout}.
 */
@Service
public class AuthService {

    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String ACCOUNT_LOCKED = "ACCOUNT_LOCKED";
    public static final String ACCOUNT_DISABLED = "ACCOUNT_DISABLED";
    public static final String SIGN_IN_NOT_CONFIGURED = "SIGN_IN_NOT_CONFIGURED";

    private final AccessStore store;
    private final PasswordEncoder passwords;
    private final TokenService tokens;
    private final AuthProperties properties;
    private final AuditWriter audit;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final String dummyHash;

    public AuthService(AccessStore store, PasswordEncoder passwords, TokenService tokens, AuthProperties properties,
                       AuditWriter audit, PlatformTransactionManager transactionManager, Clock clock) {
        this.store = store;
        this.passwords = passwords;
        this.tokens = tokens;
        this.properties = properties;
        this.audit = audit;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.dummyHash = passwords.encode("not-a-real-password-" + UUID.randomUUID());
    }

    public LoginResponse login(String username, String password) {
        if (!properties.enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, SIGN_IN_NOT_CONFIGURED, "Sign-in is not configured on this server");
        }
        String normalised = username.strip().toLowerCase(java.util.Locale.ROOT);
        UserRow user = store.findUserByUsername(normalised).orElse(null);
        if (user == null) {
            passwords.matches(password, dummyHash);
            throw invalid();
        }
        Instant now = clock.instant();
        if (user.lockedUntil() != null && user.lockedUntil().isAfter(now)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ACCOUNT_LOCKED,
                    "Too many wrong passwords. Try again after " + user.lockedUntil() + " or ask an administrator to unlock the account");
        }
        if (!passwords.matches(password, user.passwordHash())) {
            int attempts = user.failedAttempts() + 1;
            boolean lock = attempts >= properties.maxFailedAttempts();
            transactions.executeWithoutResult(status -> {
                store.recordFailedSignIn(user.id(), lock ? 0 : attempts, lock ? now.plus(properties.lockout()) : null);
                audit.record(new AuditEntry("app_user", user.id(), lock ? "LOCK" : "SIGN_IN_FAILED", null, null, user.id(), null,
                        Map.of(), CorrelationId.current()));
            });
            throw invalid();
        }
        if (!user.active()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ACCOUNT_DISABLED, "This account is deactivated");
        }
        return transactions.execute(status -> {
            store.recordSignIn(user.id(), now);
            audit.record(new AuditEntry("app_user", user.id(), "SIGN_IN", null, null, user.id(), null, Map.of(), CorrelationId.current()));
            SessionUser session = session(user);
            TokenService.IssuedToken token = tokens.issue(user.id(), user.username(), user.displayName(),
                    Set.copyOf(session.permissions()), user.allLocations(), session.locationIds());
            return new LoginResponse(token.value(), "Bearer", token.expiresAt(), session);
        });
    }

    /** The signed-in user's profile as it is now (permissions may have changed since the token was issued). */
    public SessionUser me(UUID userId) {
        UserRow user = store.findUser(userId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "No user " + userId));
        return session(user);
    }

    public void changePassword(UUID userId, String currentPassword, String newPassword) {
        UserRow user = store.findUser(userId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "No user " + userId));
        if (!passwords.matches(currentPassword, user.passwordHash())) {
            throw ApiException.unprocessable(INVALID_CREDENTIALS, "The current password is wrong");
        }
        if (currentPassword.equals(newPassword)) {
            throw ApiException.unprocessable(PasswordPolicy.WEAK_PASSWORD, "Choose a password different from the current one");
        }
        PasswordPolicy.check(newPassword, user.username());
        transactions.executeWithoutResult(status -> {
            store.setPassword(userId, passwords.encode(newPassword), false, userId, clock.instant());
            audit.record(AuditEntry.of("app_user", userId, "PASSWORD_CHANGE", userId, Map.of(), CorrelationId.current()));
        });
    }

    SessionUser session(UserRow user) {
        List<UUID> locations = user.allLocations() ? List.of() : store.userLocationIds(user.id());
        return new SessionUser(user.id(), user.username(), user.displayName(), new ArrayList<>(store.effectivePermissions(user.id())),
                user.allLocations(), locations, user.defaultLocationId(), user.mustChangePassword());
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS, "Wrong username or password");
    }
}
