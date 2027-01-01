package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-144: the setting tables, their rules, the seed and the permission. Every change here is rolled back. */
class SettingSchemaIT extends PostgresIntegrationTest {

    /** key | type | group | value | pending | min | max | unit */
    private static final List<String> SEED = List.of(
        "hospital.name|TEXT|HOSPITAL|-|-|1|200|-",
        "hospital.registration_number|TEXT|HOSPITAL|-|-|1|100|-",
        "hospital.address|TEXT|HOSPITAL|-|-|1|500|-",
        "hospital.phone|TEXT|HOSPITAL|-|-|1|40|-",
        "hospital.email|EMAIL|HOSPITAL|-|-|3|254|-",
        "hospital.logo|DOCUMENT|HOSPITAL|-|-|-|-|-",
        "money.currency|TEXT|MONEY|LKR|-|3|3|-",
        "money.tax_rate|DECIMAL|MONEY|0|-|0|100|PERCENT",
        "money.rounding|DECIMAL|MONEY|1|-|0.01|1000|MONEY",
        "money.consultation_price_item|INTEGER|MONEY|-|-|1|2147483647|-",
        "money.consultation_follow_up_price_item|INTEGER|MONEY|-|-|1|2147483647|-",
        "money.non_paying_charges_bed|CHOICE|MONEY|-|-|-|-|-",
        "money.non_paying_charges_meals|CHOICE|MONEY|-|-|-|-|-",
        "money.non_paying_charges_therapy|CHOICE|MONEY|-|-|-|-|-",
        "money.non_paying_charges_pharmacy|CHOICE|MONEY|-|-|-|-|-",
        "money.non_paying_charges_service|CHOICE|MONEY|-|-|-|-|-",
        "money.non_paying_charges_package|CHOICE|MONEY|-|-|-|-|-",
        "money.non_paying_charges_oil|CHOICE|MONEY|-|-|-|-|-",
        "security.idle_timeout|INTEGER|SECURITY|15|-|1|480|MINUTES",
        "security.session_max_length|INTEGER|SECURITY|12|-|1|168|HOURS",
        "security.mfa|CHOICE|SECURITY|-|-|-|-|-",
        "security.password_min_length|INTEGER|SECURITY|10|-|8|128|CHARACTERS",
        "security.reset_link_validity|INTEGER|SECURITY|30|-|5|1440|MINUTES",
        "security.lockout_attempts|INTEGER|SECURITY|-|-|3|20|TIMES",
        "security.access_token_lifetime|INTEGER|SECURITY|15|-|1|60|MINUTES",
        "ward.round_times|TIME_LIST|WARD|-|06:00,10:00,14:00,18:00,22:00|1|24|-",
        "ward.vitals_interval|INTEGER|WARD|-|4|1|24|HOURS",
        "ward.meal_times|TIME_LIST|WARD|-|-|1|8|-",
        "ward.therapy_slot_times|TIME_LIST|WARD|-|-|1|48|-",
        "ward.therapy_buffer|INTEGER|WARD|15|-|0|120|MINUTES",
        "ward.therapy_same_sex|CHOICE|WARD|YES|-|-|-|-",
        "ward.heat_bp_systolic_min|INTEGER|WARD|-|-|1|300|-",
        "ward.heat_bp_systolic_max|INTEGER|WARD|-|-|1|300|-",
        "ward.heat_bp_diastolic_min|INTEGER|WARD|-|-|1|300|-",
        "ward.heat_bp_diastolic_max|INTEGER|WARD|-|-|1|300|-",
        "limits.discount_auto_approve|DECIMAL|LIMITS|10|-|0|100|PERCENT",
        "limits.price_change_approval|DECIMAL|LIMITS|30|-|0|100|PERCENT",
        "limits.minimum_advance|DECIMAL|LIMITS|1000|-|0|10000000|MONEY",
        "limits.cashier_difference_alert|DECIMAL|LIMITS|1000|-|0|10000000|MONEY",
        "limits.expiry_warning|INTEGER|LIMITS|90|-|1|1095|DAYS",
        "limits.grn_min_shelf_life|INTEGER|LIMITS|180|-|0|1825|DAYS",
        "limits.production_loss|DECIMAL|LIMITS|10|-|0|100|PERCENT",
        "limits.count_tolerance_labelled|DECIMAL|LIMITS|0|-|0|100|PERCENT",
        "limits.count_tolerance_raw|DECIMAL|LIMITS|2|-|0|100|PERCENT",
        "limits.default_advance|DECIMAL|LIMITS|30|-|0|100|PERCENT",
        "limits.token_slot|INTEGER|LIMITS|10|-|1|240|MINUTES",
        "limits.late_arrival|INTEGER|LIMITS|15|-|0|240|MINUTES",
        "limits.follow_up_window|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.package_validity|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.package_cancel_window|INTEGER|LIMITS|-|-|0|3650|DAYS",
        "limits.package_nearly_used|INTEGER|LIMITS|2|-|0|100|TIMES",
        "limits.duplicate_same_name|INTEGER|LIMITS|55|-|0|1000|-",
        "limits.duplicate_similar_name|INTEGER|LIMITS|30|-|0|1000|-",
        "limits.duplicate_same_dob|INTEGER|LIMITS|30|-|0|1000|-",
        "limits.duplicate_same_phone|INTEGER|LIMITS|40|-|0|1000|-",
        "limits.duplicate_same_nic|INTEGER|LIMITS|70|-|0|1000|-",
        "limits.duplicate_flag_threshold|INTEGER|LIMITS|30|-|0|1000|-",
        "limits.duplicate_name_max_edits|INTEGER|LIMITS|2|-|0|10|-",
        "limits.shelf_life_bark|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_roots|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_seeds|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_powder|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_oil|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_milk|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_ghee|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_resin|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_binder|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.shelf_life_fresh_leaves|INTEGER|LIMITS|-|-|1|3650|DAYS",
        "limits.document_max_size|INTEGER|LIMITS|10|-|1|20|-",
        "limits.medicine_conversion_max|INTEGER|LIMITS|500|-|1|100000|-",
        "limits.household_measures_in_orders|CHOICE|LIMITS|NO|-|-|-|-",
        "security.document_link_validity|INTEGER|SECURITY|5|-|1|60|MINUTES",
        "offline.upload_warning|INTEGER|OFFLINE|4|-|1|168|HOURS",
        "offline.admin_alert|INTEGER|OFFLINE|24|-|1|720|HOURS",
        "offline.history_months|INTEGER|OFFLINE|12|-|1|120|-");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private void rolledBack(Runnable body) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private void rejected(String sql, String constraint) {
        rolledBack(() -> assertThatThrownBy(() -> jdbc.update(sql)).hasMessageContaining(constraint));
    }

    private static String insert(String columns, String values) {
        return "INSERT INTO core.setting (setting_key, group_code, sort_order, value_type, label_en" + columns
            + ") VALUES (" + values + ")";
    }

    @Test
    void theSeedHoldsEveryKeyWithItsTypeDefaultRangeAndUnit() {
        List<String> rows = jdbc.query("SELECT setting_key, value_type, group_code, value, pending_value, min_value, "
            + "max_value, unit FROM core.setting WHERE setting_key NOT LIKE 'it.%' ORDER BY group_code, sort_order",
            (rs, i) -> {
                List<String> cells = new ArrayList<>();
                for (int c = 1; c <= 8; c++) {
                    String cell = rs.getString(c);
                    cells.add(cell == null ? "-" : cell);
                }
                return String.join("|", cells);
            });
        assertThat(rows).containsExactlyInAnyOrderElementsOf(SEED);
    }

    @Test
    void theSeedHasLabelsInThreeLanguagesAndASourceOnEveryDefault() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.setting WHERE btrim(coalesce(label_si, '')) = '' "
            + "OR btrim(coalesce(label_ta, '')) = ''", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.setting WHERE (value IS NOT NULL OR "
            + "pending_value IS NOT NULL) AND source IS NULL", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT setting_key FROM core.setting WHERE requires_clinical_approval",
            String.class)).containsExactlyInAnyOrder("ward.round_times", "ward.vitals_interval", "ward.meal_times",
            "limits.household_measures_in_orders", "ward.heat_bp_systolic_min", "ward.heat_bp_systolic_max",
            "ward.heat_bp_diastolic_min", "ward.heat_bp_diastolic_max");
        assertThat(jdbc.queryForObject("SELECT choices FROM core.setting WHERE setting_key = 'security.mfa'",
            String.class)).isEqualTo("ALL,ADMIN_CASHIER,OPTIONAL");
    }

    /** The screen lists a group by sort order, so a shared number would mix unrelated rows together. */
    @Test
    void theShelfLifeSettingsAreListedTogetherAndNoSortOrderIsShared() {
        assertThat(jdbc.queryForList("SELECT group_code || ' ' || sort_order FROM core.setting WHERE setting_key "
            + "NOT LIKE 'it.%' GROUP BY group_code, sort_order HAVING count(*) > 1", String.class)).isEmpty();
        List<String> limits = jdbc.queryForList("SELECT setting_key FROM core.setting WHERE group_code = 'LIMITS' "
            + "AND setting_key NOT LIKE 'it.%' ORDER BY sort_order", String.class);
        List<String> shelfLives = limits.stream().filter(k -> k.startsWith("limits.shelf_life_")).toList();
        assertThat(shelfLives).hasSize(10);
        assertThat(limits).containsSubsequence(shelfLives);
        assertThat(limits.indexOf(shelfLives.getLast()) - limits.indexOf(shelfLives.getFirst())).isEqualTo(9);
    }

    @Test
    void settingKeysConstantsAreExactlyTheSeededKeys() throws Exception {
        List<String> constants = new ArrayList<>();
        for (Field field : SettingKeys.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                constants.add((String) field.get(null));
            }
        }
        assertThat(constants).containsExactlyInAnyOrderElementsOf(
            jdbc.queryForList("SELECT setting_key FROM core.setting", String.class));
    }

    @Test
    void theDatabaseRefusesABadSettingRow() {
        rejected(insert("", "'NoDots', 'MONEY', 1, 'TEXT', 'x'"), "setting_key_format");
        rejected(insert("", "'money.currency', 'MONEY', 1, 'TEXT', 'x'"), "setting_setting_key_key");
        rejected(insert("", "'it.group', 'OTHER', 1, 'TEXT', 'x'"), "setting_group_code");
        rejected(insert("", "'it.type', 'MONEY', 1, 'BOOLEAN', 'x'"), "setting_value_type");
        rejected(insert("", "'it.label', 'MONEY', 1, 'TEXT', '  '"), "setting_label_en_not_blank");
        rejected(insert(", value", "'it.blank', 'MONEY', 1, 'TEXT', 'x', ' '"), "setting_value_not_blank");
        rejected(insert(", requires_clinical_approval, pending_value",
            "'it.blank_pending', 'WARD', 1, 'TEXT', 'x', true, ' '"), "setting_value_not_blank");
        rejected(insert(", requires_clinical_approval, pending_value, pending_by",
            "'it.proposer', 'WARD', 1, 'TEXT', 'x', true, 'a', -1"), "setting_pending_by_fkey");
        rejected(insert(", updated_by", "'it.updater', 'MONEY', 1, 'TEXT', 'x', -1"), "setting_updated_by_fkey");
        rejected(insert(", unit", "'it.unit', 'MONEY', 1, 'TEXT', 'x', 'KG'"), "setting_unit");
        rejected(insert(", min_value, max_value", "'it.range', 'MONEY', 1, 'INTEGER', 'x', 5, 4"), "setting_min_max");
        rejected(insert("", "'it.choice', 'MONEY', 1, 'CHOICE', 'x'"), "setting_choices_only_for_choice");
        rejected(insert(", choices", "'it.choices', 'MONEY', 1, 'TEXT', 'x', 'A,B'"), "setting_choices_only_for_choice");
        rejected(insert(", pending_value", "'it.pending', 'MONEY', 1, 'TEXT', 'x', 'a'"),
            "setting_pending_only_clinical");
        rejected(insert(", requires_clinical_approval, pending_at", "'it.at', 'WARD', 1, 'TEXT', 'x', true, now()"),
            "setting_pending_details");
    }

    @Test
    void aSettingRowCannotBeDeletedOrChangeItsKeyTypeOrApprovalRule() {
        String where = " WHERE setting_key = 'money.tax_rate'";
        rejected("DELETE FROM core.setting" + where, "cannot be deleted");
        rejected("UPDATE core.setting SET setting_key = 'money.other'" + where, "cannot change");
        rejected("UPDATE core.setting SET value_type = 'TEXT'" + where, "cannot change");
        rejected("UPDATE core.setting SET requires_clinical_approval = true" + where, "cannot change");
    }

    @Test
    void historyIsAppendOnly() {
        String add = "INSERT INTO core.setting_history (setting_id, action, new_value, changed_by) "
            + "SELECT s.id, ?, '1', ? FROM core.setting s WHERE s.setting_key = 'money.tax_rate'";
        for (String statement : List.of("UPDATE core.setting_history SET new_value = '2'",
                "DELETE FROM core.setting_history", "TRUNCATE core.setting_history")) {
            rolledBack(() -> {
                jdbc.update(add, "CHANGED", newUser());
                assertThatThrownBy(() -> jdbc.execute(statement)).hasMessageContaining("append-only");
            });
        }
        rolledBack(() -> assertThatThrownBy(() -> jdbc.update(add, "OTHER", newUser()))
            .hasMessageContaining("setting_history_action"));
        rolledBack(() -> assertThatThrownBy(() -> jdbc.update(add, "CHANGED", -1L))
            .hasMessageContaining("setting_history_changed_by_fkey"));
        rolledBack(() -> assertThatThrownBy(() -> jdbc.update("INSERT INTO core.setting_history (setting_id, action, "
            + "new_value, changed_by) VALUES (-1, 'CHANGED', '1', ?)", newUser()))
            .hasMessageContaining("setting_history_setting_id_fkey"));
    }

    private long newUser() {
        return jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) "
            + "VALUES (gen_random_uuid()::text, 'Test') RETURNING id", Long.class);
    }

    @Test
    void theSeedNeverOverwritesAnAdminsValue() {
        rolledBack(() -> {
            jdbc.update("UPDATE core.setting SET value = '7' WHERE setting_key = 'money.tax_rate'");
            jdbc.execute(script("R__core_setting.sql"));
            assertThat(jdbc.queryForObject("SELECT value FROM core.setting WHERE setting_key = 'money.tax_rate'",
                String.class)).isEqualTo("7");
        });
    }

    /** AHMS-247: an installation that changed a rule in the old table keeps it when the rows are first seeded. */
    @Test
    void theDuplicateRuleSettingsStartFromTheValuesAlreadyStored() {
        Map<String, String> keys = Map.of("SAME_NAME", "same_name", "SIMILAR_NAME", "similar_name",
            "SAME_DOB", "same_dob", "SAME_PHONE", "same_phone", "SAME_NIC", "same_nic",
            "FLAG_THRESHOLD", "flag_threshold", "SIMILAR_NAME_MAX_EDITS", "name_max_edits");
        rolledBack(() -> {
            // Stands in for a database that does not have the rows yet. Rows cannot be deleted, so rename them.
            jdbc.execute("ALTER TABLE core.setting DISABLE TRIGGER setting_protect");
            jdbc.update("UPDATE core.setting SET setting_key = 'it.' || setting_key "
                + "WHERE setting_key LIKE 'limits.duplicate%'");
            jdbc.update("UPDATE patient.duplicate_rule SET value = value + 1");

            jdbc.execute(script("R__core_setting.sql"));

            keys.forEach((rule, key) -> assertThat(jdbc.queryForObject(
                "SELECT value FROM core.setting WHERE setting_key = ?", String.class, "limits.duplicate_" + key))
                .as(rule)
                .isEqualTo(jdbc.queryForObject("SELECT value::text FROM patient.duplicate_rule WHERE rule_key = ?",
                    String.class, rule)));
        });
    }

    /** An installation that already has the DOCTOR role: the role seed adds nothing, so V016 has to grant. */
    @Test
    void theMigrationGrantsTheApprovalKeyToAnExistingDoctorRole() {
        String migration = script("V016__core_setting.sql");
        String grant = migration.substring(migration.indexOf("-- [existing-installation]"));
        rolledBack(() -> {
            jdbc.update("DELETE FROM core.permission WHERE key = 'settings.clinical.approve'");
            jdbc.execute(grant);
            List<Map<String, Object>> grants = jdbc.queryForList("SELECT r.code, rp.limited FROM core.role_permission rp "
                + "JOIN core.role r ON r.id = rp.role_id JOIN core.permission p ON p.id = rp.permission_id "
                + "WHERE p.key = 'settings.clinical.approve'");
            assertThat(grants).containsExactly(Map.of("code", "DOCTOR", "limited", false));
        });
    }

    @Test
    void theMigrationMovesTheMedicineLimitsOfAnExistingInstallationBelowTheShelfLives() {
        rolledBack(() -> {
            jdbc.update("UPDATE core.setting SET sort_order = 210 WHERE setting_key = 'limits.medicine_conversion_max'");
            jdbc.update("UPDATE core.setting SET sort_order = 220 "
                + "WHERE setting_key = 'limits.household_measures_in_orders'");
            jdbc.execute(script("V041__core_setting_medicine_limit_order.sql"));
            assertThat(jdbc.queryForList("SELECT sort_order FROM core.setting WHERE setting_key IN "
                + "('limits.medicine_conversion_max', 'limits.household_measures_in_orders') ORDER BY sort_order",
                Integer.class)).containsExactly(310, 320);
        });
    }

    private static String script(String name) {
        try {
            return new ClassPathResource("db/migration/" + name).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
