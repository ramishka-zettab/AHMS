package com.zettab.ahms.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-118: identity tables, permission catalogue and default roles (matrix from the system plan). */
class IdentitySchemaIT extends PostgresIntegrationTest {

    private static final List<String> ROLES = List.of(
        "ADMIN", "RECEPTION", "DOCTOR", "NURSE", "THERAPIST", "PHARMACIST", "CASHIER", "STORE1_KEEPER", "STORE2_KEEPER");

    /**
     * Key, then one character per role in ROLES order: F = full, L = limited, . = no grant.
     * Copied from the plan docs/superpowers/plans/2026-12-19-ahms-118-identity-schema-permissions.md.
     */
    private static final String[][] MATRIX = {
        {"patient.view", "LFFFLLL.."},
        {"patient.create", ".F......."},
        {"duplicate.review", "F........"},
        {"appointment.manage", ".F......."},
        // AHMS-139
        {"queue.serve", "..F......"},
        {"consultation.view", "..FLL...."},
        {"diagnosis.edit", "........."},
        {"prescription.enter", ".....F..."},
        {"prescription.verify", ".....F..."},
        {"admission.create", "..F......"},
        {"discharge.authorize", "..F......"},
        {"bed.allocate", ".LFF....."},
        {"nursing.note", "..FF....."},
        {"vitals.record", "..FF....."},
        {"mar.administer", "...F....."},
        {"therapy.session.record", "..L.F...."},
        // AHMS-61
        {"treatment.plan.manage", "..F.F...."},
        {"pharmacy.dispense", ".....F..."},
        {"catalogue.manage", ".....F..."},
        {"inventory.receive", ".....F..."},
        {"inventory.adjust", ".....F..."},
        // AHMS-133
        {"inventory.view", ".....F..."},
        // AHMS-53
        {"package.sell", "LF....F.."},
        {"package.cancel", "F........"},
        {"invoice.create", "......F.."},
        {"invoice.finalize", "......F.."},
        {"invoice.discount", "F.....L.."},
        {"payment.receive", "......F.."},
        {"refund.request", "......F.."},
        {"refund.approve", "F........"},
        {"report.financial", "F....LL.."},
        // AHMS-146
        {"report.view", "F....FFFF"},
        // AHMS-63
        {"patient.document.view", ".FF......"},
        {"patient.document.upload", ".FF......"},
        {"user.manage", "F........"},
        {"role.manage", "F........"},
        {"audit.view", "F........"},
        {"transfer.request", ".....F..."},
        {"transfer.issue", ".....L.FF"},
        {"transfer.receive", ".....L.FF"},
        // AHMS-109
        {"stock.count.approve", "F........"},
        {"qc.approve", "........F"},
        {"recipe.manage", "L.......F"},
        {"production.record", "L.......F"},
        {"dayprint.print", "FF.F.FFFF"},
        {"sync.status.view", "F....LLLL"},
        {"conflict.resolve", "F....LLLL"},
        {"user.scope.assign", "F........"},
        {"settings.edit", "F........"},
        // AHMS-144
        {"settings.clinical.approve", "..F......"},
    };

    private static final List<String> STORE_ACTIONS = List.of("view", "receive", "issue", "count");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    DataSource dataSource;

    private void rolledBack(Runnable body) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    /** Expected grants as "ROLE:key" mapped to limited (true/false). */
    private static Map<String, Boolean> expectedGrants() {
        Map<String, Boolean> grants = new LinkedHashMap<>();
        for (String[] row : MATRIX) {
            assertThat(row[1]).hasSize(ROLES.size());
            for (int i = 0; i < ROLES.size(); i++) {
                char cell = row[1].charAt(i);
                if (cell != '.') {
                    grants.put(ROLES.get(i) + ":" + row[0], cell == 'L');
                }
            }
        }
        for (String action : STORE_ACTIONS) {
            grants.put("ADMIN:store1." + action, true);
            grants.put("STORE1_KEEPER:store1." + action, false);
            grants.put("ADMIN:store2." + action, true);
            grants.put("STORE2_KEEPER:store2." + action, false);
        }
        return grants;
    }

    private static Set<String> expectedKeys() {
        Set<String> keys = new TreeSet<>();
        for (String[] row : MATRIX) {
            keys.add(row[0]);
        }
        for (String action : STORE_ACTIONS) {
            keys.add("store1." + action);
            keys.add("store2." + action);
        }
        return keys;
    }

    private Map<String, Boolean> actualGrants() {
        Map<String, Boolean> actual = new HashMap<>();
        jdbc.query("SELECT r.code, p.key, rp.limited FROM core.role_permission rp "
                + "JOIN core.role r ON r.id = rp.role_id JOIN core.permission p ON p.id = rp.permission_id",
            rs -> {
                actual.put(rs.getString(1) + ":" + rs.getString(2), rs.getBoolean(3));
            });
        return actual;
    }

    /** Runs a migration script on the current transaction's connection (so a rollback undoes it). */
    private void runScript(String name) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + name)).populate(connection);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private Map<String, String> columns(String table) {
        Map<String, String> columns = new HashMap<>();
        jdbc.query("SELECT column_name, data_type || ':' || is_nullable FROM information_schema.columns "
                + "WHERE table_schema = 'core' AND table_name = ?",
            rs -> {
                columns.put(rs.getString(1), rs.getString(2));
            }, table);
        return columns;
    }

    @Test
    void allSixTablesExistWithTheirColumns() {
        assertThat(columns("app_user")).containsOnlyKeys(
                "id", "username", "display_name", "status", "mfa_enabled", "last_sign_in_at", "created_at", "email",
                "disabled_reason")
            .containsEntry("username", "character varying:NO")
            .containsEntry("status", "character varying:NO")
            .containsEntry("mfa_enabled", "boolean:NO")
            .containsEntry("last_sign_in_at", "timestamp with time zone:YES")
            .containsEntry("created_at", "timestamp with time zone:NO");
        assertThat(columns("role")).containsOnlyKeys(
            "id", "code", "name", "description", "created_at", "can_see", "cannot_see", "lock_version");
        assertThat(columns("permission")).containsOnlyKeys("id", "key", "description", "area")
            .containsEntry("description", "text:NO").containsEntry("area", "character varying:NO");
        assertThat(columns("role_permission")).containsOnlyKeys("role_id", "permission_id", "limited")
            .containsEntry("limited", "boolean:NO");
        assertThat(columns("user_role")).containsOnlyKeys("user_id", "role_id");
        assertThat(columns("user_store_scope")).containsOnlyKeys("user_id", "location_code", "level");
    }

    @Test
    void usernameAndRoleCodeAreUnique() {
        rolledBack(() -> {
            jdbc.update("INSERT INTO core.app_user (username, display_name) VALUES ('it-dup', 'A')");
            assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO core.app_user (username, display_name) VALUES ('it-dup', 'B')"))
                .hasMessageContaining("app_user_username_lower_key");
        });
        rolledBack(() -> assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO core.role (code, name) VALUES ('ADMIN', 'Again')"))
            .hasMessageContaining("role_code_key"));
    }

    @Test
    void usernamesDifferingOnlyByCaseAreRejected() {
        rolledBack(() -> {
            jdbc.update("INSERT INTO core.app_user (username, display_name) VALUES ('it-Case', 'A')");
            assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO core.app_user (username, display_name) VALUES ('it-case', 'B')"))
                .hasMessageContaining("app_user_username_lower_key");
        });
    }

    @Test
    void onlyTheCaseInsensitiveUniqueRuleExistsOnUsername() {
        Integer oldConstraints = jdbc.queryForObject(
            "SELECT count(*) FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace "
                + "WHERE n.nspname = 'core' AND c.conname = 'app_user_username_key'", Integer.class);
        assertThat(oldConstraints).isZero();
        Boolean unique = jdbc.queryForObject(
            "SELECT i.indisunique FROM pg_index i JOIN pg_class ic ON ic.oid = i.indexrelid "
                + "JOIN pg_namespace n ON n.oid = ic.relnamespace "
                + "WHERE n.nspname = 'core' AND ic.relname = 'app_user_username_lower_key'", Boolean.class);
        assertThat(unique).isTrue();
    }

    @Test
    void userStatusMustBeKnown() {
        rolledBack(() -> {
            for (String ok : List.of("ACTIVE", "LOCKED", "DISABLED")) {
                jdbc.update("INSERT INTO core.app_user (username, display_name, status) VALUES (?, 'U', ?)",
                    "it-" + ok, ok);
            }
            assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO core.app_user (username, display_name, status) VALUES ('it-bad', 'U', 'GONE')"))
                .hasMessageContaining("app_user_status");
        });
    }

    @Test
    void newUserIsActiveWithoutMfa() {
        rolledBack(() -> {
            jdbc.update("INSERT INTO core.app_user (username, display_name) VALUES ('it-new', 'N')");
            Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, mfa_enabled FROM core.app_user WHERE username = 'it-new'");
            assertThat(row).containsEntry("status", "ACTIVE").containsEntry("mfa_enabled", false);
        });
    }

    @Test
    void storeScopeLevelMustBeKnown() {
        rolledBack(() -> {
            long user = jdbc.queryForObject(
                "INSERT INTO core.app_user (username, display_name) VALUES ('it-scope', 'S') RETURNING id", Long.class);
            for (String ok : List.of("NONE", "VIEW", "FULL")) {
                jdbc.update("INSERT INTO core.user_store_scope (user_id, location_code, level) VALUES (?, ?, ?)",
                    user, "LOC-" + ok, ok);
            }
            assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO core.user_store_scope (user_id, location_code, level) VALUES (?, 'LOC-X', 'ALL')", user))
                .hasMessageContaining("user_store_scope_level");
        });
    }

    @Test
    void permissionKeyFormatIsChecked() {
        for (String bad : List.of("Patient.View", "patient", "patient..view", ".patient", "patient.view.", "pa tient.view")) {
            rolledBack(() -> assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO core.permission (key, description, area) VALUES (?, 'x', 'test')", bad))
                .as(bad).hasMessageContaining("permission_key_format"));
        }
        rolledBack(() -> jdbc.update(
            "INSERT INTO core.permission (key, description, area) VALUES ('it.good_key.x1', 'x', 'test')"));
    }

    @Test
    void catalogueIsExactlyThePlanKeys() {
        List<String> keys = jdbc.queryForList("SELECT key FROM core.permission ORDER BY key", String.class);
        assertThat(keys).hasSize(58).containsExactlyElementsOf(expectedKeys());
    }

    @Test
    void everyPermissionHasDescriptionAndKnownArea() {
        List<String> areas = jdbc.queryForList("SELECT DISTINCT area FROM core.permission", String.class);
        assertThat(areas).isNotEmpty().isSubsetOf("patient", "clinical", "inpatient", "pharmacy", "stores", "billing",
            "admin", "reports", "sync");
        Integer blank = jdbc.queryForObject(
            "SELECT count(*) FROM core.permission WHERE btrim(description) = '' OR btrim(area) = ''", Integer.class);
        assertThat(blank).isZero();
    }

    @Test
    void theNineDefaultRolesExist() {
        List<String> codes = jdbc.queryForList("SELECT code FROM core.role", String.class);
        assertThat(codes).containsExactlyInAnyOrderElementsOf(ROLES);
    }

    @Test
    void everyCellOfTheDefaultMatrixMatches() {
        assertThat(actualGrants()).isEqualTo(expectedGrants());
    }

    @Test
    void oneUserCanHoldSeveralRoles() {
        rolledBack(() -> {
            long user = jdbc.queryForObject(
                "INSERT INTO core.app_user (username, display_name) VALUES ('it-multi', 'M') RETURNING id", Long.class);
            jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role "
                + "WHERE code IN ('PHARMACIST', 'CASHIER')", user);
            Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM core.user_role WHERE user_id = ?", Integer.class, user);
            assertThat(count).isEqualTo(2);
            assertThatThrownBy(() -> jdbc.update("INSERT INTO core.user_role (user_id, role_id) "
                + "SELECT ?, id FROM core.role WHERE code = 'CASHIER'", user))
                .hasMessageContaining("user_role_pkey");
        });
    }

    @Test
    void rerunningRoleDefaultsDoesNotRestoreARemovedGrantOrDuplicateRoles() {
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.role_permission WHERE role_id = (SELECT id FROM core.role WHERE code = 'CASHIER') "
                + "AND permission_id = (SELECT id FROM core.permission WHERE key = 'payment.receive')");
            int rolesBefore = jdbc.queryForObject("SELECT count(*) FROM core.role", Integer.class);
            runScript("R__core_role_defaults.sql");
            Integer restored = jdbc.queryForObject(
                "SELECT count(*) FROM core.role_permission rp JOIN core.role r ON r.id = rp.role_id "
                    + "JOIN core.permission p ON p.id = rp.permission_id "
                    + "WHERE r.code = 'CASHIER' AND p.key = 'payment.receive'", Integer.class);
            assertThat(restored).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM core.role", Integer.class)).isEqualTo(rolesBefore);
        });
    }

    @Test
    void aRoleThatIsMissingGetsItsDefaultsOnRerun() {
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.role WHERE code = 'NURSE'");
            runScript("R__core_role_defaults.sql");
            Map<String, Boolean> actual = new HashMap<>(actualGrants());
            actual.keySet().removeIf(k -> !k.startsWith("NURSE:"));
            Map<String, Boolean> expected = new HashMap<>(expectedGrants());
            expected.keySet().removeIf(k -> !k.startsWith("NURSE:"));
            assertThat(expected).isNotEmpty();
            assertThat(actual).isEqualTo(expected);
        });
    }

    @Test
    void anExistingPharmacistRoleGetsTheStockViewKey() {
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.role_permission WHERE permission_id = "
                + "(SELECT id FROM core.permission WHERE key = 'inventory.view')");
            runScript("V035__core_inventory_view_permission.sql");
            runScript("V035__core_inventory_view_permission.sql");
            assertThat(actualGrants()).isEqualTo(expectedGrants());
        });
    }

    @Test
    void existingRolesGetTheReportViewKey() {
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.role_permission WHERE permission_id = "
                + "(SELECT id FROM core.permission WHERE key = 'report.view')");
            runScript("V037__core_report_view_permission.sql");
            runScript("V037__core_report_view_permission.sql");
            assertThat(actualGrants()).isEqualTo(expectedGrants());
        });
    }

    @Test
    void anExistingDoctorRoleGetsTheQueueServeKey() {
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.role_permission WHERE permission_id = "
                + "(SELECT id FROM core.permission WHERE key = 'queue.serve')");
            runScript("V043__core_queue_serve_permission.sql");
            runScript("V043__core_queue_serve_permission.sql");
            assertThat(actualGrants()).isEqualTo(expectedGrants());
        });
    }

    @Test
    void existingRolesGetThePatientDocumentKeys() {
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.role_permission WHERE permission_id IN "
                + "(SELECT id FROM core.permission WHERE key LIKE 'patient.document.%')");
            runScript("V046__patient_document_permissions.sql");
            runScript("V046__patient_document_permissions.sql");
            assertThat(actualGrants()).isEqualTo(expectedGrants());
        });
    }

    @Test
    void aQueueServeGrantThatAdminRemovedIsNotPutBack() {
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.role_permission WHERE permission_id = "
                + "(SELECT id FROM core.permission WHERE key = 'queue.serve')");
            runScript("R__core_role_defaults.sql");
            assertThat(actualGrants()).doesNotContainKey("DOCTOR:queue.serve");
        });
    }

    @Test
    void rerunningTheCatalogueIsIdempotentAndLeavesGrantsAlone() {
        rolledBack(() -> {
            jdbc.update("UPDATE core.permission SET description = 'changed' WHERE key = 'patient.view'");
            Map<String, Boolean> before = actualGrants();
            runScript("R__core_permission_catalogue.sql");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM core.permission", Integer.class)).isEqualTo(58);
            assertThat(jdbc.queryForObject(
                "SELECT description FROM core.permission WHERE key = 'patient.view'", String.class))
                .isNotEqualTo("changed");
            assertThat(actualGrants()).isEqualTo(before);
        });
    }

    @Test
    void everySeededKeyIsDocumented() throws IOException {
        // Backend tests run with the working directory backend/, so the repo root is one level up.
        String text = Files.readString(Path.of("..", "docs", "security", "rbac-permissions.md"));
        List<String> missing = new ArrayList<>();
        for (String key : jdbc.queryForList("SELECT key FROM core.permission", String.class)) {
            if (!text.contains("`" + key + "`")) {
                missing.add(key);
            }
        }
        assertThat(missing).isEmpty();
    }
}
