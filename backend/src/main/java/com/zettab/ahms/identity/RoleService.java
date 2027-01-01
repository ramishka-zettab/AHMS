package com.zettab.ahms.identity;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.auth.PasswordResetService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeLevel;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creates and edits roles: name, permission grants and store access (AHMS-141). A change applies to each user's next
 * request. Every change is audited with what the role held before and after.
 */
@Service
public class RoleService {

    private static final int MIN_NAME_LENGTH = 3;
    private static final String ENTITY = "role";
    private static final String ADMIN_CODE = "ADMIN";
    private static final String ROLE_MANAGE = "role.manage";
    /** Without these no one could manage access again. */
    private static final List<String> ADMIN_MUST_KEEP = List.of("role.manage", "user.manage", "user.scope.assign");

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final PasswordResetService resets;

    RoleService(JdbcTemplate jdbc, AuditService audit, PasswordResetService resets) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.resets = resets;
    }

    @Transactional(readOnly = true)
    public List<PermissionView> permissions() {
        return jdbc.query("SELECT key, description, area FROM core.permission ORDER BY area, key",
            (rs, i) -> new PermissionView(rs.getString("key"), rs.getString("description"), rs.getString("area"),
                LimitedGrants.KEYS.contains(rs.getString("key"))));
    }

    // One snapshot for all the queries: old grants with a new lockVersion would pass the check on save.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<RoleView> list() {
        return views(null);
    }

    @Transactional
    public RoleView create(RoleRequest request, AhmsPrincipal actor, String ip) {
        String name = validate(request);
        UserChanges.lock(jdbc);
        // The permission may have been taken away, or the account disabled, while waiting for the lock.
        UserChanges.requireStillHolds(jdbc, actor, ROLE_MANAGE);
        requireNarrowableLimits(request, Map.of());
        // The code is permanent and only used by the system, so it is not derived from the name.
        Long id;
        try {
            id = jdbc.queryForObject("INSERT INTO core.role (code, name) VALUES (?, ?) RETURNING id", Long.class,
                "CUSTOM_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(), name);
        } catch (DuplicateKeyException e) {
            throw invalid("name", "NameTaken");
        }
        saveAccess(id, request);
        RoleView created = find(id);
        record("ROLE_CREATED", created, null, actor.userId(), ip);
        return created;
    }

    @Transactional
    public RoleView update(long id, RoleRequest request, AhmsPrincipal actor, String ip) {
        String name = validate(request);
        UserChanges.lock(jdbc);
        UserChanges.requireStillHolds(jdbc, actor, ROLE_MANAGE);
        List<String> codes = jdbc.queryForList("SELECT code FROM core.role WHERE id = ? FOR UPDATE", String.class, id);
        if (codes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (ADMIN_CODE.equals(codes.get(0))
            && !ADMIN_MUST_KEEP.stream().allMatch(key -> request.grants().get(key) == GrantAccess.FULL)) {
            throw invalid("grants", "AdminMustKeep");
        }
        RoleView old = find(id);
        requireNarrowableLimits(request, old.grants());
        int rows;
        try {
            rows = jdbc.update("UPDATE core.role SET name = ?, lock_version = lock_version + 1 "
                + "WHERE id = ? AND lock_version = ?", name, id, request.lockVersion());
        } catch (DuplicateKeyException e) {
            throw invalid("name", "NameTaken");
        }
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        jdbc.update("DELETE FROM core.role_permission WHERE role_id = ?", id);
        jdbc.update("DELETE FROM core.role_store_scope WHERE role_id = ?", id);
        saveAccess(id, request);
        RoleView updated = find(id);
        if (ADMIN_MUST_KEEP.stream().anyMatch(key -> old.grants().containsKey(key) != updated.grants().containsKey(key))) {
            // Locked as link creation locks them, so a link being made now is seen here or made under the new grants.
            jdbc.queryForList("SELECT id FROM core.app_user WHERE id IN (SELECT user_id FROM core.user_role "
                + "WHERE role_id = ?) ORDER BY id FOR NO KEY UPDATE", Long.class, id)
                .forEach(resets::cancelOpenLinks);
        }
        record("ROLE_CHANGED", updated, old, actor.userId(), ip);
        return updated;
    }

    private String validate(RoleRequest request) {
        String name = request.name().strip();
        if (name.length() < MIN_NAME_LENGTH) {
            throw invalid("name", "TooShort");
        }
        if (name.indexOf('\0') >= 0) {
            throw invalid("name", "Pattern");
        }
        Stores.requireKnown(request.stores());
        List<String> known = jdbc.queryForList("SELECT key FROM core.permission", String.class);
        if (!known.containsAll(request.grants().keySet())) {
            throw invalid("grants", "UnknownPermission");
        }
        return name;
    }

    /** A limited grant the role already has is kept, so that a default role can still be saved. */
    private static void requireNarrowableLimits(RoleRequest request, Map<String, GrantAccess> held) {
        if (request.grants().entrySet().stream()
                .anyMatch(g -> g.getValue() == GrantAccess.LIMITED && !LimitedGrants.KEYS.contains(g.getKey())
                    && held.get(g.getKey()) != GrantAccess.LIMITED)) {
            throw invalid("grants", "LimitedNotAllowed");
        }
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private void saveAccess(long roleId, RoleRequest request) {
        request.grants().forEach((key, access) -> jdbc.update(
            "INSERT INTO core.role_permission (role_id, permission_id, limited) "
                + "SELECT ?, id, ? FROM core.permission WHERE key = ?", roleId, access == GrantAccess.LIMITED, key));
        request.stores().forEach((code, level) -> {
            if (level != ScopeLevel.NONE) {
                jdbc.update("INSERT INTO core.role_store_scope (role_id, location_code, level) VALUES (?, ?, ?)",
                    roleId, code, level.name());
            }
        });
    }

    private RoleView find(long id) {
        return views(id).get(0);
    }

    /** All roles, or the one with the given id. */
    private List<RoleView> views(Long id) {
        Map<Long, Map<String, GrantAccess>> grants = new HashMap<>();
        Map<Long, Map<String, ScopeLevel>> stores = new HashMap<>();
        Object[] args = id == null ? new Object[0] : new Object[] {id};
        jdbc.query("SELECT rp.role_id, p.key, rp.limited FROM core.role_permission rp "
            + "JOIN core.permission p ON p.id = rp.permission_id" + (id == null ? "" : " WHERE rp.role_id = ?"),
            rs -> {
                grants.computeIfAbsent(rs.getLong("role_id"), k -> new TreeMap<>())
                    .put(rs.getString("key"), rs.getBoolean("limited") ? GrantAccess.LIMITED : GrantAccess.FULL);
            }, args);
        jdbc.query("SELECT role_id, location_code, level FROM core.role_store_scope"
            + (id == null ? "" : " WHERE role_id = ?"),
            rs -> {
                stores.computeIfAbsent(rs.getLong("role_id"), k -> new HashMap<>())
                    .put(rs.getString("location_code"), ScopeLevel.valueOf(rs.getString("level")));
            }, args);
        return new ArrayList<>(jdbc.query("SELECT id, code, name, can_see, cannot_see, lock_version FROM core.role"
            + (id == null ? "" : " WHERE id = ?") + " ORDER BY id",
            (rs, i) -> new RoleView(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                rs.getString("can_see"), rs.getString("cannot_see"), rs.getLong("lock_version"),
                grants.getOrDefault(rs.getLong("id"), Map.of()),
                Stores.complete(stores.getOrDefault(rs.getLong("id"), Map.of()))),
            args));
    }

    private static String describe(RoleView role) {
        String grants = role.grants().entrySet().stream()
            .map(e -> e.getKey() + ":" + e.getValue())
            .collect(Collectors.joining(","));
        return "grants=" + grants + "; stores=" + Stores.describe(role.stores());
    }

    /** The name is admin-typed text, so it stays out of the permanent log; the row says only that it changed. */
    private void record(String action, RoleView role, RoleView old, String actor, String ip) {
        Map<String, String> details = new HashMap<>();
        if (old != null) {
            details.put("before", describe(old));
            details.put("renamed", String.valueOf(!old.name().equals(role.name())));
        }
        details.put("after", describe(role));
        audit.record(new AuditEvent(actor, null, ip, action, ENTITY, String.valueOf(role.id()), null, null, details));
    }
}
