package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Builds principals from the seeded roles (AHMS-118). Every test runs in a transaction that is rolled back. */
class PrincipalLoaderIT extends PostgresIntegrationTest {

    @Autowired
    PrincipalLoader loader;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private void inRolledBackTransaction(Consumer<JdbcTemplate> body) {
        tx.executeWithoutResult(status -> {
            body.accept(jdbc);
            status.setRollbackOnly();
        });
    }

    private long newUser(String status) {
        return jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name, status) VALUES (?, 'Test', ?) RETURNING id",
            Long.class, "u-" + UUID.randomUUID(), status);
    }

    private void giveRole(long userId, String roleCode) {
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role WHERE code = ?",
            userId, roleCode);
    }

    @Test
    void doctorGetsSeededGrants() {
        inRolledBackTransaction(j -> {
            long id = newUser("ACTIVE");
            giveRole(id, "DOCTOR");
            AhmsPrincipal p = loader.load(id).orElseThrow();
            assertThat(p.userId()).isEqualTo(String.valueOf(id));
            assertThat(p.holds("patient.view")).isTrue();
            assertThat(p.holds("diagnosis.edit")).isFalse();
            assertThat(p.holds("store1.view")).isFalse();
        });
    }

    @Test
    void userWithNoRolesHoldsNothing() {
        inRolledBackTransaction(j -> {
            AhmsPrincipal p = loader.load(newUser("ACTIVE")).orElseThrow();
            assertThat(p.grants()).isEmpty();
            assertThat(p.storeScope()).isEmpty();
            assertThat(p.wardIds()).isEmpty();
        });
    }

    @Test
    void fullGrantBeatsLimitedAcrossRoles() {
        inRolledBackTransaction(j -> {
            long id = newUser("ACTIVE");
            giveRole(id, "ADMIN");
            assertThat(loader.load(id).orElseThrow().isLimited("store1.view")).isTrue();
            giveRole(id, "STORE1_KEEPER");
            AhmsPrincipal p = loader.load(id).orElseThrow();
            assertThat(p.holds("store1.view")).isTrue();
            assertThat(p.isLimited("store1.view")).isFalse();
            assertThat(p.holds("user.manage")).isTrue();
        });
    }

    @Test
    void userStoreScopeIsLoaded() {
        inRolledBackTransaction(j -> {
            long id = newUser("ACTIVE");
            j.update("INSERT INTO core.user_store_scope (user_id, location_code, level) VALUES (?, 'S1', 'FULL'), (?, 'S2', 'VIEW')",
                id, id);
            AhmsPrincipal p = loader.load(id).orElseThrow();
            assertThat(p.levelAt("S1")).isEqualTo(ScopeLevel.FULL);
            assertThat(p.levelAt("S2")).isEqualTo(ScopeLevel.VIEW);
            assertThat(p.levelAt("S3")).isEqualTo(ScopeLevel.NONE);
        });
    }

    @Test
    void userWardAssignmentIsLoadedForThatUserOnly() {
        inRolledBackTransaction(j -> {
            long nurse = newUser("ACTIVE");
            long other = newUser("ACTIVE");
            j.update("INSERT INTO core.user_ward (user_id, ward_code) VALUES (?, 'W1'), (?, 'W2'), (?, 'W3')",
                nurse, nurse, other);
            AhmsPrincipal p = loader.load(nurse).orElseThrow();
            assertThat(p.wardIds()).containsExactlyInAnyOrder("W1", "W2");
            DataScope.of(p).requireWard("W1");
            assertThatThrownBy(() -> DataScope.of(p).requireWard("W3")).isInstanceOf(ScopeViolationException.class);
        });
    }

    @Test
    void sameWardCannotBeAssignedTwiceToOneUser() {
        inRolledBackTransaction(j -> {
            long id = newUser("ACTIVE");
            j.update("INSERT INTO core.user_ward (user_id, ward_code) VALUES (?, 'W1')", id);
            assertThatThrownBy(
                () -> j.update("INSERT INTO core.user_ward (user_id, ward_code) VALUES (?, 'W1')", id))
                .isInstanceOf(DuplicateKeyException.class);
        });
    }

    @Test
    void wardAssignmentIsRemovedWithTheUser() {
        inRolledBackTransaction(j -> {
            long id = newUser("ACTIVE");
            j.update("INSERT INTO core.user_ward (user_id, ward_code) VALUES (?, 'W1')", id);
            j.update("DELETE FROM core.app_user WHERE id = ?", id);
            assertThat(j.queryForObject("SELECT count(*) FROM core.user_ward WHERE user_id = ?", Integer.class, id))
                .isZero();
        });
    }

    @Test
    void lockedOrUnknownUserLoadsNothing() {
        inRolledBackTransaction(j -> {
            assertThat(loader.load(newUser("LOCKED"))).isEmpty();
            assertThat(loader.load(-1L)).isEmpty();
        });
    }
}
