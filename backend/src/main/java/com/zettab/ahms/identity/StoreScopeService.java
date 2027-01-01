package com.zettab.ahms.identity;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.auth.PasswordResetService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
import com.zettab.ahms.security.ScopeLevel;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Store access set on a user (AHMS-141). It applies from the user's next request and is audited before and after. Changing
 * the stores of a user who holds {@code role.manage} needs {@code role.manage} too (AHMS-284), and so does raising one's
 * own level (AHMS-289). */
@Service
public class StoreScopeService {

    private static final String SCOPE_ASSIGN = "user.scope.assign";
    private static final String ROLE_MANAGE = "role.manage";
    private static final String SELECT_USER = "SELECT id, username, display_name FROM core.app_user";

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    private final PasswordResetService resets;
    private final PrincipalLoader principals;

    StoreScopeService(JdbcTemplate jdbc, AuditService audit, PasswordResetService resets,
            PrincipalLoader principals) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.resets = resets;
        this.principals = principals;
    }

    @Transactional(readOnly = true)
    public PageResult<UserScopeView> list(PageQuery query) {
        long total = jdbc.queryForObject("SELECT count(*) FROM core.app_user", Long.class);
        List<UserScopeView> users = jdbc.query(SELECT_USER + " ORDER BY display_name, id LIMIT ? OFFSET ?",
            (rs, i) -> view(rs.getLong("id"), rs.getString("username"), rs.getString("display_name")),
            query.size(), (long) query.page() * query.size());
        return PageResult.of(users, query, total);
    }

    @Transactional
    public UserScopeView save(long userId, StoreScopeRequest request, AhmsPrincipal actor, String ip) {
        Stores.requireKnown(request.stores());
        UserChanges.lock(jdbc);
        UserChanges.requireStillHolds(jdbc, actor, SCOPE_ASSIGN);
        // The lock keeps two admins from recording the same "before".
        if (jdbc.queryForList("SELECT id FROM core.app_user WHERE id = ? FOR UPDATE", Long.class, userId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        UserChanges.requireMayTouch(jdbc, actor, userId);
        if (String.valueOf(userId).equals(actor.userId())) {
            requireNoRaise(request, userId, actor);
        } else {
            // Or a level could be removed, a reset link made and used, and the level put back.
            UserChanges.requireCovers(jdbc, principals, actor, userId);
        }
        String before = Stores.describe(own(userId));
        request.stores().forEach((code, level) -> {
            jdbc.update("DELETE FROM core.user_store_scope WHERE user_id = ? AND location_code = ?", userId, code);
            if (level != ScopeLevel.NONE) {
                jdbc.update("INSERT INTO core.user_store_scope (user_id, location_code, level) VALUES (?, ?, ?)",
                    userId, code, level.name());
            }
        });
        String after = Stores.describe(own(userId));
        if (!before.equals(after)) {
            // A link is checked against the account's access only when it is made.
            resets.cancelOpenLinks(userId);
        }
        audit.record(new AuditEvent(actor.userId(), null, ip, "STORE_SCOPE_CHANGED", "user_store_scope", String.valueOf(userId),
            null, null, Map.of("before", before, "after", after)));
        return jdbc.queryForObject(SELECT_USER + " WHERE id = ?",
            (rs, i) -> view(userId, rs.getString("username"), rs.getString("display_name")), userId);
    }

    private void requireNoRaise(StoreScopeRequest request, long userId, AhmsPrincipal actor) {
        if (UserChanges.holdsNow(jdbc, actor, ROLE_MANAGE)) {
            return;
        }
        // Against the account's own rows, not what its roles add: an own level stays when the role is taken away.
        Map<String, ScopeLevel> own = own(userId);
        if (request.stores().entrySet().stream()
                .anyMatch(e -> e.getValue().compareTo(own.getOrDefault(e.getKey(), ScopeLevel.NONE)) > 0)) {
            throw new AccessDeniedException("role.manage is needed to raise your own store access");
        }
    }

    private UserScopeView view(long userId, String username, String displayName) {
        List<String> roles = jdbc.queryForList("SELECT r.name FROM core.user_role ur "
            + "JOIN core.role r ON r.id = ur.role_id WHERE ur.user_id = ? ORDER BY r.name", String.class, userId);
        Map<String, ScopeLevel> fromRoles = new HashMap<>();
        jdbc.query("SELECT s.location_code, s.level FROM core.user_role ur "
            + "JOIN core.role_store_scope s ON s.role_id = ur.role_id WHERE ur.user_id = ?",
            rs -> {
                fromRoles.merge(rs.getString("location_code"), ScopeLevel.valueOf(rs.getString("level")),
                    ScopeLevel::higher);
            }, userId);
        return new UserScopeView(userId, username, displayName, roles, Stores.complete(own(userId)),
            Stores.complete(fromRoles));
    }

    private Map<String, ScopeLevel> own(long userId) {
        Map<String, ScopeLevel> levels = new HashMap<>();
        jdbc.query("SELECT location_code, level FROM core.user_store_scope WHERE user_id = ?",
            rs -> { levels.put(rs.getString("location_code"), ScopeLevel.valueOf(rs.getString("level"))); }, userId);
        return levels;
    }
}
