package com.zettab.ahms.identity;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.security.AhmsPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Lists, adds and removes the wards a user is assigned to ({@code core.user_ward}, AHMS-240). A change takes effect
 * at the user's next request, because the principal is built for each one. Every change is audited with the hash of the
 * user's ward set before and after it; the audit row holds the user id and ward code only. Changing the wards of a user
 * who holds {@code role.manage} needs {@code role.manage} too (AHMS-261).
 */
@Service
public class UserWardService {

    static final int MAX_CODE_LENGTH = 50;
    static final String CODE_PATTERN = "[A-Z0-9][A-Z0-9_]*";
    private static final String ENTITY = "user_ward";
    private static final String ROLE_MANAGE = "role.manage";
    private static final String HASH_ALGORITHM = "SHA-256";
    private static final char SEPARATOR = '\n';

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    UserWardService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** The user's ward codes in alphabetical order. */
    @Transactional(readOnly = true)
    public List<String> list(long userId) {
        requireUser(userId);
        return wards(userId);
    }

    @Transactional
    public void add(long userId, String wardCode, AhmsPrincipal actor, String ip) {
        UserChanges.lock(jdbc);
        lockUser(userId);
        requireMayTouch(actor, userId);
        String before = wardSetHash(userId);
        try {
            jdbc.update("INSERT INTO core.user_ward (user_id, ward_code) VALUES (?, ?)", userId, wardCode);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        record("USER_WARD_ADDED", userId, wardCode, before, actor.userId(), ip);
    }

    @Transactional
    public void remove(long userId, String wardCode, AhmsPrincipal actor, String ip) {
        UserChanges.lock(jdbc);
        lockUser(userId);
        requireMayTouch(actor, userId);
        String before = wardSetHash(userId);
        int rows = jdbc.update("DELETE FROM core.user_ward WHERE user_id = ? AND ward_code = ?", userId, wardCode);
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        record("USER_WARD_REMOVED", userId, wardCode, before, actor.userId(), ip);
    }

    private void record(String action, long userId, String wardCode, String beforeHash, String actor, String ip) {
        audit.record(new AuditEvent(actor, null, ip, action, ENTITY, String.valueOf(userId), beforeHash,
            wardSetHash(userId), Map.of("ward", wardCode)));
    }

    private void requireUser(long userId) {
        Integer found = jdbc.queryForObject("SELECT count(*) FROM core.app_user WHERE id = ?", Integer.class, userId);
        if (found == null || found == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    /** Locks the user row, so two admins changing the same user's wards cannot record the same "before". */
    private void lockUser(long userId) {
        List<Long> locked = jdbc.queryForList("SELECT id FROM core.app_user WHERE id = ? FOR UPDATE", Long.class, userId);
        if (locked.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    /** As for the other changes to a user (UserAdminService): ward scope of a role manager is not for others to set. */
    private void requireMayTouch(AhmsPrincipal actor, long userId) {
        Boolean roleManager = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM core.user_role ur "
            + "JOIN core.role_permission rp ON rp.role_id = ur.role_id "
            + "JOIN core.permission p ON p.id = rp.permission_id WHERE ur.user_id = ? AND p.key = ?)",
            Boolean.class, userId, ROLE_MANAGE);
        if (Boolean.TRUE.equals(roleManager) && (!actor.holds(ROLE_MANAGE)
                || UserChanges.lostSinceRequestStarted(jdbc, actor.userId(), ROLE_MANAGE))) {
            throw new AccessDeniedException("role.manage is needed for this user");
        }
    }

    private List<String> wards(long userId) {
        return jdbc.queryForList("SELECT ward_code FROM core.user_ward WHERE user_id = ? ORDER BY ward_code",
            String.class, userId);
    }

    /** SHA-256 (lowercase hex) of the sorted ward codes, so the audit row proves the set without storing it twice. */
    private String wardSetHash(long userId) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            for (String code : wards(userId)) {
                digest.update(code.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) SEPARATOR);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(HASH_ALGORITHM + " is required by the JDK", e);
        }
    }
}
