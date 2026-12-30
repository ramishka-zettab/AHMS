package com.zettab.ahms.security;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Builds an {@link AhmsPrincipal} from the identity tables. It is read on every signed-in request (AHMS-123), so a role,
 * scope, ward or status change applies at once. The grants of all roles add up; for the same key a
 * full grant beats a limited one.
 */
@Component
public class PrincipalLoader {

    private static final String ACTIVE = "ACTIVE";

    private final JdbcTemplate jdbc;

    PrincipalLoader(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The principal, or empty when the user does not exist or is not {@code ACTIVE}. */
    public Optional<AhmsPrincipal> load(long userId) {
        Integer active = jdbc.queryForObject(
            "SELECT count(*) FROM core.app_user WHERE id = ? AND status = ?", Integer.class, userId, ACTIVE);
        if (active == null || active == 0) {
            return Optional.empty();
        }
        return Optional.of(build(userId));
    }

    /**
     * The principal of an account in any status, or empty when there is no such account. Only for applying a held
     * offline entry as its author, who may have been disabled since (AHMS-273): never to let anyone in.
     */
    public Optional<AhmsPrincipal> loadAnyStatus(long userId) {
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM core.app_user WHERE id = ?)", Boolean.class, userId));
        return exists ? Optional.of(build(userId)) : Optional.empty();
    }

    private AhmsPrincipal build(long userId) {
        Map<String, Boolean> grants = new HashMap<>();
        jdbc.query(
            "SELECT p.key, bool_and(rp.limited) AS limited FROM core.user_role ur "
                + "JOIN core.role_permission rp ON rp.role_id = ur.role_id "
                + "JOIN core.permission p ON p.id = rp.permission_id "
                + "WHERE ur.user_id = ? GROUP BY p.key",
            rs -> { grants.put(rs.getString("key"), rs.getBoolean("limited")); }, userId);
        Map<String, ScopeLevel> scope = new HashMap<>();
        // The user's own level and each role's level: the highest wins (AHMS-141).
        jdbc.query("SELECT location_code, level FROM core.user_store_scope WHERE user_id = ? "
            + "UNION ALL SELECT s.location_code, s.level FROM core.user_role ur "
            + "JOIN core.role_store_scope s ON s.role_id = ur.role_id WHERE ur.user_id = ?",
            rs -> {
                scope.merge(rs.getString("location_code"), ScopeLevel.valueOf(rs.getString("level")),
                    ScopeLevel::higher);
            }, userId, userId);
        Set<String> wards = new HashSet<>();
        jdbc.query("SELECT ward_code FROM core.user_ward WHERE user_id = ?",
            rs -> { wards.add(rs.getString("ward_code")); }, userId);
        return new AhmsPrincipal(String.valueOf(userId), grants, scope, wards);
    }
}
