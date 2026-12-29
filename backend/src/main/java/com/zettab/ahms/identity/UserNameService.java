package com.zettab.ahms.identity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Display names by user id, for modules that show who someone is, such as the doctor of a visit. */
@Service
public class UserNameService {

    private final JdbcTemplate jdbc;

    UserNameService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Map<Long, String> names(List<Long> ids) {
        Map<Long, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        String marks = String.join(", ", ids.stream().map(id -> "?").toList());
        jdbc.query("SELECT id, display_name FROM core.app_user WHERE id IN (" + marks + ")",
            rs -> {
                names.put(rs.getLong("id"), rs.getString("display_name"));
            }, ids.toArray());
        return names;
    }

    /** Whether the account exists and is not disabled. */
    @Transactional(readOnly = true)
    public boolean isEnabled(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM core.app_user WHERE id = ? AND status <> 'DISABLED')", Boolean.class, id));
    }

    /** Every account that is not disabled, by name, for choosing who someone is. */
    @Transactional(readOnly = true)
    public List<UserName> enabled() {
        return jdbc.query("SELECT id, display_name FROM core.app_user WHERE status <> 'DISABLED' "
            + "ORDER BY display_name, id", (rs, i) -> new UserName(rs.getLong("id"), rs.getString("display_name")));
    }
}
