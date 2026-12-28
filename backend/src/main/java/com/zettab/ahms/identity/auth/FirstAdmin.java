package com.zettab.ahms.identity.auth;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the first admin from {@code FIRST_ADMIN_USERNAME} and {@code FIRST_ADMIN_PASSWORD} (AHMS-123), only while
 * no user holds the ADMIN role: without it nobody could sign in to create a user. A mistake in the two values stops
 * the start. The values are never logged or put in a message.
 */
@Component
class FirstAdmin implements ApplicationRunner {

    static final String CREATED = "FIRST_ADMIN_CREATED";
    private static final String ADMIN_ROLE = "ADMIN";
    private static final String ACTOR = "system";
    private static final String DISPLAY_NAME = "Administrator";
    /** Key of the advisory lock that makes instances starting together take turns. */
    private static final long LOCK_KEY = 1_230_001L;
    private static final Logger LOG = LoggerFactory.getLogger(FirstAdmin.class);

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final PasswordHasher hasher;
    private final SignInSettings settings;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final String username;
    private final String password;

    FirstAdmin(JdbcTemplate jdbc, AuditService audit, PasswordHasher hasher, SignInSettings settings, Clock clock,
            PlatformTransactionManager txManager,
            @Value("${ahms.security.first-admin.username:}") String username,
            @Value("${ahms.security.first-admin.password:}") String password) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.hasher = hasher;
        this.settings = settings;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.username = username;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        create(username, password);
    }

    void create(String name, String secret) {
        boolean noName = name == null || name.isBlank();
        boolean noSecret = secret == null || secret.isBlank();
        if (noName && noSecret) {
            return;
        }
        if (noName || noSecret) {
            throw new IllegalStateException("Set both FIRST_ADMIN_USERNAME and FIRST_ADMIN_PASSWORD, or neither");
        }
        if (adminExists()) {
            return;
        }
        String trimmed = name.strip();
        if (trimmed.length() > PasswordRules.MAX_USERNAME) {
            throw new IllegalStateException("FIRST_ADMIN_USERNAME is too long");
        }
        if (PasswordRules.tooLong(secret) || PasswordRules.tooShort(secret, settings.passwordMinLength())) {
            throw new IllegalStateException("FIRST_ADMIN_PASSWORD does not meet the password length rules");
        }
        String hash = hasher.hash(secret);
        tx.executeWithoutResult(status -> insert(trimmed, hash));
    }

    private void insert(String name, String hash) {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, LOCK_KEY);
        if (adminExists()) {
            return;
        }
        Integer taken = jdbc.queryForObject("SELECT count(*) FROM core.app_user WHERE lower(username) = lower(?)",
            Integer.class, name);
        if (taken != null && taken > 0) {
            throw new IllegalStateException("FIRST_ADMIN_USERNAME belongs to a user who is not an admin; "
                + "that account is not changed, choose another name");
        }
        Long id = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) VALUES (?, ?) RETURNING id",
            Long.class, name, DISPLAY_NAME);
        jdbc.update("INSERT INTO core.user_credential (user_id, password_hash, password_changed_at) VALUES (?, ?, ?)",
            id, hash, OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        int granted = jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role "
            + "WHERE code = ?", id, ADMIN_ROLE);
        if (granted != 1) {
            throw new IllegalStateException("The ADMIN role does not exist");
        }
        audit.record(new AuditEvent(ACTOR, null, null, CREATED, AuthService.ENTITY, String.valueOf(id), null, null,
            null));
        LOG.info("First admin account created");
    }

    private boolean adminExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM core.user_role ur "
            + "JOIN core.role r ON r.id = ur.role_id WHERE r.code = ?)", Boolean.class, ADMIN_ROLE));
    }
}
