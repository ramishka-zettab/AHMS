package com.zettab.ahms.identity;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.auth.PasswordResetService;
import com.zettab.ahms.identity.auth.ResetLinkView;
import com.zettab.ahms.refdata.RefItem;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Staff accounts (AHMS-137). Users are never deleted. Every change takes one lock first, so two admins cannot disable
 * each other at the same time and leave no admin.
 */
@Service
public class UserAdminService {

    private static final int MIN_NAME_LENGTH = 4;
    private static final int MIN_REASON_LENGTH = 4;
    private static final String ENTITY = "user";
    private static final String ADMIN_CODE = "ADMIN";
    private static final String ROLE_MANAGE = "role.manage";
    private static final String SCOPE_ASSIGN = "user.scope.assign";
    private static final String USER_MANAGE = "user.manage";
    private static final String DISABLED = "DISABLED";
    private static final String DISABLE_REASONS = "user_disable_reason";

    private static final String HAS_PASSWORD =
        "EXISTS (SELECT 1 FROM core.user_credential c WHERE c.user_id = u.id)";
    /** Fixed SQL, never built from input. */
    private static final String STATUS =
        "CASE WHEN u.status = 'ACTIVE' AND NOT " + HAS_PASSWORD + " THEN 'INVITED' ELSE u.status END";
    private static final Set<String> STATUSES = Set.of("ACTIVE", "INVITED", "LOCKED", "DISABLED");
    /** An admin who can sign in today. */
    private static final String USABLE_ADMIN = "u.status = 'ACTIVE' AND " + HAS_PASSWORD
        + " AND EXISTS (SELECT 1 FROM core.user_role ur JOIN core.role r ON r.id = ur.role_id "
        + "WHERE ur.user_id = u.id AND r.code = '" + ADMIN_CODE + "')";
    private static final String RESTRICTED_ROLES = "SELECT rp.role_id FROM core.role_permission rp "
        + "JOIN core.permission p ON p.id = rp.permission_id WHERE p.key = '" + ROLE_MANAGE + "'";
    private static final String SELECT_USER = "SELECT u.id, u.display_name, u.username, u.email, " + STATUS
        + " AS shown_status, u.mfa_enabled, u.last_sign_in_at, u.disabled_reason FROM core.app_user u";

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final PasswordResetService resets;
    private final ReferenceDataService referenceData;
    private final PrincipalLoader principals;

    UserAdminService(JdbcTemplate jdbc, AuditService audit, PasswordResetService resets,
            ReferenceDataService referenceData, PrincipalLoader principals) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.resets = resets;
        this.referenceData = referenceData;
        this.principals = principals;
    }

    @Transactional(readOnly = true)
    public PageResult<UserView> list(Long roleId, String status, PageQuery query) {
        List<String> conditions = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (roleId != null) {
            conditions.add("EXISTS (SELECT 1 FROM core.user_role ur WHERE ur.user_id = u.id AND ur.role_id = ?)");
            args.add(roleId);
        }
        if (status != null) {
            if (!STATUSES.contains(status)) {
                throw invalid("status", "UnknownCode");
            }
            conditions.add("(" + STATUS + ") = ?");
            args.add(status);
        }
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        long total = jdbc.queryForObject("SELECT count(*) FROM core.app_user u" + where, Long.class, args.toArray());
        args.add(query.size());
        args.add((long) query.page() * query.size());
        return PageResult.of(users(where + " ORDER BY u.display_name, u.id LIMIT ? OFFSET ?", args.toArray()), query,
            total);
    }

    @Transactional(readOnly = true)
    public UserSummaryView summary() {
        String active = "u.status = 'ACTIVE' AND " + HAS_PASSWORD;
        return jdbc.queryForObject("SELECT count(*) AS total, "
                + "count(*) FILTER (WHERE " + active + ") AS active, "
                + "count(*) FILTER (WHERE " + active + " AND u.mfa_enabled) AS two_step, "
                + "count(*) FILTER (WHERE u.status = 'DISABLED') AS disabled, "
                + "count(*) FILTER (WHERE " + USABLE_ADMIN + ") AS admins FROM core.app_user u",
            (rs, i) -> {
                long usable = rs.getLong("active");
                int percent = usable == 0 ? 0 : (int) Math.round(100.0 * rs.getLong("two_step") / usable);
                return new UserSummaryView(usable, rs.getLong("total"), rs.getLong("disabled"), rs.getLong("admins"),
                    percent);
            });
    }

    @Transactional(readOnly = true)
    public List<AssignableRoleView> roles() {
        return jdbc.query("SELECT id, code, name, id IN (" + RESTRICTED_ROLES + ") AS restricted "
                + "FROM core.role ORDER BY id",
            (rs, i) -> new AssignableRoleView(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                rs.getBoolean("restricted")));
    }

    @Transactional
    public InvitedUserView add(NewUserRequest request, AhmsPrincipal actor, String ip) {
        String name = request.name().strip();
        if (name.length() < MIN_NAME_LENGTH) {
            throw invalid("name", "TooShort");
        }
        if (name.indexOf('\0') >= 0) {
            throw invalid("name", "Pattern");
        }
        String email = request.email().toLowerCase(Locale.ROOT);
        lockChanges(actor);
        requireMayAssign(actor, request.roleIds());
        Long id;
        try {
            id = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, email) VALUES (?, ?, ?) "
                + "RETURNING id", Long.class, email, name, email);
        } catch (DuplicateKeyException e) {
            throw invalid("email", "EmailTaken");
        }
        saveRoles(id, request.roleIds());
        record("USER_ADDED", id, actor, ip, Map.of("roles", describe(request.roleIds())));
        ResetLinkView link = resets.inviteLink(id, actor, ip);
        return new InvitedUserView(find(id), link);
    }

    @Transactional
    public UserView changeRoles(long id, UserRolesRequest request, AhmsPrincipal actor, String ip) {
        String reason = request.reason().strip();
        if (reason.length() < MIN_REASON_LENGTH) {
            throw invalid("reason", "TooShort");
        }
        if (reason.indexOf('\0') >= 0) {
            throw invalid("reason", "Pattern");
        }
        lockChanges(actor);
        String status = lock(id);
        UserChanges.requireMayTouch(jdbc, actor, id);
        // Also here, or the account could be emptied, given a reset link and then given its roles back.
        UserChanges.requireCovers(jdbc, principals, actor, id);
        requireMayAssign(actor, request.roleIds());
        if (String.valueOf(id).equals(actor.userId()) && !UserChanges.holdsNow(jdbc, actor, ROLE_MANAGE)) {
            throw new AccessDeniedException("role.manage is needed to change your own roles");
        }
        if (DISABLED.equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        Set<Long> before = Set.copyOf(
            jdbc.queryForList("SELECT role_id FROM core.user_role WHERE user_id = ?", Long.class, id));
        if (before.equals(request.roleIds())) {
            throw invalid("roleIds", "Unchanged");
        }
        Long admin = jdbc.queryForObject("SELECT id FROM core.role WHERE code = ?", Long.class, ADMIN_CODE);
        if (before.contains(admin) && !request.roleIds().contains(admin)) {
            requireAnotherAdmin(id);
        }
        jdbc.update("DELETE FROM core.user_role WHERE user_id = ?", id);
        saveRoles(id, request.roleIds());
        resets.cancelOpenLinks(id);
        Long change = jdbc.queryForObject("INSERT INTO core.user_role_change (user_id, reason, changed_by) "
            + "VALUES (?, ?, ?) RETURNING id", Long.class, id, reason, actor.userId());
        record("USER_ROLES_CHANGED", id, actor, ip, Map.of("before", describe(before),
            "after", describe(request.roleIds()), "changeId", String.valueOf(change)));
        return find(id);
    }

    @Transactional
    public UserView disable(long id, String reason, AhmsPrincipal actor, String ip) {
        boolean known = referenceData.find(DISABLE_REASONS).stream().flatMap(list -> list.items().stream())
            .filter(RefItem::active).anyMatch(item -> item.code().equals(reason));
        if (!known) {
            throw invalid("reason", "UnknownCode");
        }
        lockChanges(actor);
        String status = lock(id);
        UserChanges.requireMayTouch(jdbc, actor, id);
        UserChanges.requireCovers(jdbc, principals, actor, id);
        if (String.valueOf(id).equals(actor.userId())) {
            throw invalid("reason", "CannotDisableSelf");
        }
        if (DISABLED.equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM core.user_role ur "
                + "JOIN core.role r ON r.id = ur.role_id WHERE ur.user_id = ? AND r.code = ?)", Boolean.class, id,
                ADMIN_CODE))) {
            requireAnotherAdmin(id);
        }
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED', disabled_reason = ? WHERE id = ?", reason, id);
        resets.cancelOpenLinks(id);
        // Ended, not only refused: enabling must not bring an old session back.
        int ended = jdbc.update("UPDATE core.auth_session SET ended_at = now(), end_reason = 'USER_DISABLED' "
            + "WHERE user_id = ? AND ended_at IS NULL", id);
        record("USER_DISABLED", id, actor, ip, Map.of("reason", reason, "sessionsEnded", String.valueOf(ended)));
        return find(id);
    }

    /** The old password goes too, so the user has to set a new one with the link. */
    @Transactional
    public InvitedUserView enable(long id, AhmsPrincipal actor, String ip) {
        lockChanges(actor);
        String status = lock(id);
        UserChanges.requireMayTouch(jdbc, actor, id);
        UserChanges.requireCovers(jdbc, principals, actor, id);
        if (!DISABLED.equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        jdbc.update("UPDATE core.app_user SET status = 'ACTIVE', disabled_reason = NULL WHERE id = ?", id);
        jdbc.update("DELETE FROM core.user_credential WHERE user_id = ?", id);
        record("USER_ENABLED", id, actor, ip, null);
        ResetLinkView link = resets.createLink(id, actor, ip);
        return new InvitedUserView(find(id), link);
    }

    /** The user's status with the row locked, as sign-in locks it; 404 when there is no such user. */
    private String lock(long id) {
        List<String> status = jdbc.queryForList("SELECT status FROM core.app_user WHERE id = ? FOR NO KEY UPDATE",
            String.class, id);
        if (status.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return status.get(0);
    }

    /** One change at a time; the caller may have lost the right to make it while waiting. */
    private void lockChanges(AhmsPrincipal actor) {
        UserChanges.lock(jdbc);
        UserChanges.requireStillHolds(jdbc, actor, USER_MANAGE);
    }

    /** Whoever manages users but not roles must not be able to make, change or shut out someone who manages roles. */
    private void requireMayGive(AhmsPrincipal actor, Set<Long> roleIds) {
        if (UserChanges.holdsNow(jdbc, actor, ROLE_MANAGE)) {
            return;
        }
        List<Long> restricted = jdbc.queryForList(RESTRICTED_ROLES, Long.class);
        if (roleIds.stream().anyMatch(restricted::contains)) {
            throw new AccessDeniedException("role.manage is needed for this user or role");
        }
    }

    /** Giving roles is assigning access, which has its own permission. */
    private void requireMayAssign(AhmsPrincipal actor, Set<Long> roleIds) {
        if (!UserChanges.holdsNow(jdbc, actor, SCOPE_ASSIGN)) {
            throw new AccessDeniedException("user.scope.assign is needed to give roles");
        }
        requireMayGive(actor, roleIds);
    }

    private void requireAnotherAdmin(long userId) {
        Long others = jdbc.queryForObject("SELECT count(*) FROM core.app_user u WHERE u.id <> ? AND " + USABLE_ADMIN,
            Long.class, userId);
        if (others == null || others == 0) {
            throw invalid("user", "LastAdmin");
        }
    }

    private void saveRoles(long userId, Set<Long> roleIds) {
        for (Long roleId : roleIds) {
            if (jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role WHERE id = ?",
                    userId, roleId) != 1) {
                throw invalid("roleIds", "UnknownCode");
            }
        }
    }

    private UserView find(long id) {
        return users(" WHERE u.id = ?", id).get(0);
    }

    private List<UserView> users(String rest, Object... args) {
        List<UserView> found = jdbc.query(SELECT_USER + rest, (rs, i) -> {
            OffsetDateTime seen = rs.getObject("last_sign_in_at", OffsetDateTime.class);
            return new UserView(rs.getLong("id"), rs.getString("display_name"), rs.getString("username"),
                rs.getString("email"), rs.getString("shown_status"), rs.getBoolean("mfa_enabled"),
                seen == null ? null : seen.toInstant(), rs.getString("disabled_reason"), new ArrayList<>());
        }, args);
        if (found.isEmpty()) {
            return found;
        }
        Map<Long, UserView> byId = new HashMap<>();
        found.forEach(user -> byId.put(user.id(), user));
        String marks = found.stream().map(user -> "?").collect(Collectors.joining(","));
        jdbc.query("SELECT ur.user_id, r.id, r.code, r.name FROM core.user_role ur JOIN core.role r "
                + "ON r.id = ur.role_id WHERE ur.user_id IN (" + marks + ") ORDER BY r.name",
            rs -> {
                byId.get(rs.getLong("user_id")).roles()
                    .add(new UserView.Role(rs.getLong("id"), rs.getString("code"), rs.getString("name")));
            }, byId.keySet().toArray());
        return found;
    }

    private static String describe(Set<Long> roleIds) {
        return new TreeSet<>(roleIds).stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private void record(String action, long userId, AhmsPrincipal actor, String ip, Map<String, String> details) {
        audit.record(new AuditEvent(actor.userId(), null, ip, action, ENTITY, String.valueOf(userId), null, null,
            details));
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }
}
