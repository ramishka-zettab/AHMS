package com.zettab.ahms.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class BaselineMigrationIT extends PostgresIntegrationTest {

    private static final List<String> SCHEMAS = List.of(
        "core", "patient", "opd", "clinical", "ayurveda", "treatment", "ipd",
        "pharmacy", "stores", "mfg", "billing", "sync", "audit");

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void flywayAppliedTheBaselineToAnEmptyDatabase() {
        Integer applied = jdbc.queryForObject(
            "SELECT count(*) FROM flyway_schema_history WHERE script = 'V001__baseline_schemas.sql' AND success", Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void everyModuleSchemaExists() {
        List<String> existing = jdbc.queryForList(
            "SELECT schema_name FROM information_schema.schemata", String.class);
        assertThat(existing).containsAll(SCHEMAS);
    }
}
