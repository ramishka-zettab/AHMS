package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Scope SQL against a real table. Rows live in a temporary table inside a rolled-back transaction. */
class ScopeSqlIT extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PrincipalLoader loader;

    private void withProbeRows(Consumer<JdbcTemplate> body) {
        tx.executeWithoutResult(status -> {
            jdbc.execute("CREATE TEMPORARY TABLE ahms_scope_probe (id int, location_code text, owner bigint) "
                + "ON COMMIT DROP");
            jdbc.update("INSERT INTO ahms_scope_probe VALUES (1, 'S1', 1), (2, 'S1', 2), (3, 'S2', 1)");
            body.accept(jdbc);
            status.setRollbackOnly();
        });
    }

    private List<Integer> ids(SqlFragment where) {
        return jdbc.queryForList("SELECT id FROM ahms_scope_probe WHERE " + where.sql() + " ORDER BY id",
            Integer.class, where.params().toArray());
    }

    private static DataScope scopeOf(Map<String, ScopeLevel> stores) {
        return DataScope.of(new AhmsPrincipal("u1", Map.of("store1.receive", false), stores, Set.of()));
    }

    @Test
    void userScopedToS2CannotReadS1Rows() {
        withProbeRows(j -> {
            SqlFragment where = ScopeSql.storeIn("location_code",
                scopeOf(Map.of("S2", ScopeLevel.VIEW)), StoreAccess.READ, "store1.receive");
            assertThat(ids(where)).containsExactly(3);
        });
    }

    @Test
    void emptyScopeReturnsNoRows() {
        withProbeRows(j -> {
            SqlFragment where = ScopeSql.storeIn("location_code", scopeOf(Map.of()), StoreAccess.READ,
                "store1.receive");
            assertThat(where.sql()).isEqualTo("1 = 0");
            assertThat(ids(where)).isEmpty();
        });
    }

    @Test
    void storeReadInNeedsBothTheStoreLevelAndItsViewKey() {
        Map<String, String> keys = Map.of("S1", "store1.view", "S2", "store2.view");
        DataScope both = DataScope.of(new AhmsPrincipal("u1", Map.of("store1.view", true, "store2.view", false),
            Map.of("S1", ScopeLevel.VIEW, "S2", ScopeLevel.FULL), Set.of()));
        DataScope keyWithoutLevel = DataScope.of(new AhmsPrincipal("u1", Map.of("store1.view", false),
            Map.of("S1", ScopeLevel.NONE), Set.of()));
        DataScope levelWithoutKey = DataScope.of(new AhmsPrincipal("u1", Map.of("store2.view", false),
            Map.of("S1", ScopeLevel.FULL), Set.of()));

        assertThat(ScopeSql.storeReadIn("location_code", both, keys).params()).containsExactly("S1", "S2");
        assertThat(ScopeSql.storeReadIn("location_code", keyWithoutLevel, keys).sql()).isEqualTo("1 = 0");
        assertThat(ScopeSql.storeReadIn("location_code", levelWithoutKey, keys).sql()).isEqualTo("1 = 0");
    }

    @Test
    void ownedByNarrowsToTheUser() {
        withProbeRows(j -> {
            DataScope limited = DataScope.of(new AhmsPrincipal("u1", Map.of("therapy.record", true), Map.of(), Set.of()));
            DataScope full = DataScope.of(new AhmsPrincipal("u1", Map.of("therapy.record", false), Map.of(), Set.of()));
            DataScope none = DataScope.of(new AhmsPrincipal("u1", Map.of(), Map.of(), Set.of()));
            assertThat(ids(ScopeSql.ownedBy("owner", limited, "therapy.record", 1L))).containsExactly(1, 3);
            assertThat(ids(ScopeSql.ownedBy("owner", full, "therapy.record", 1L))).containsExactly(1, 2, 3);
            assertThat(ids(ScopeSql.ownedBy("owner", none, "therapy.record", 1L))).isEmpty();
        });
    }

    @Test
    void rejectsAColumnNameWithSqlInIt() {
        DataScope scope = scopeOf(Map.of("S1", ScopeLevel.FULL));
        assertThatThrownBy(() -> ScopeSql.storeIn("location_code; DROP TABLE x", scope, StoreAccess.READ,
            "store1.receive")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ScopeSql.ownedBy("owner OR 1=1", scope, "store1.receive", 1L))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void doctorFromSeededDefaultsHasNoStoreAccess() {
        tx.executeWithoutResult(status -> {
            long id = jdbc.queryForObject(
                "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Doc') RETURNING id", Long.class,
                "u-" + UUID.randomUUID());
            jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role WHERE code = 'DOCTOR'",
                id);
            DataScope scope = DataScope.of(loader.load(id).orElseThrow());
            assertThat(scope.storeLocations(StoreAccess.READ, "store1.view")).isEmpty();
            assertThat(scope.storeLocations(StoreAccess.WRITE, "store1.receive")).isEmpty();
            status.setRollbackOnly();
        });
    }
}
