package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * A mistyped key in {@code @PreAuthorize} would refuse everyone without any error. This test reads every key written
 * as {@code hasPermission(null, '<key>')} and checks it exists in the permission catalogue.
 */
class PermissionKeysExistIT extends PostgresIntegrationTest {

    private static final Pattern KEY = Pattern.compile("hasPermission\\(\\s*null\\s*,\\s*'([^']+)'\\s*\\)");

    @Autowired
    JdbcTemplate jdbc;

    static Set<String> keysIn(String expression) {
        Set<String> keys = new HashSet<>();
        Matcher matcher = KEY.matcher(expression);
        while (matcher.find()) {
            keys.add(matcher.group(1));
        }
        return keys;
    }

    static Set<String> keysNotIn(Set<String> catalogue, Set<String> used) {
        Set<String> missing = new TreeSet<>(used);
        missing.removeAll(catalogue);
        return missing;
    }

    private Set<String> catalogue() {
        return new HashSet<>(jdbc.queryForList("SELECT key FROM core.permission", String.class));
    }

    @Test
    void everyKeyWrittenInPreAuthorizeExistsInTheCatalogue() {
        JavaClasses classes = new ClassFileImporter().importPackages("com.zettab.ahms");
        Set<String> used = new TreeSet<>();
        for (JavaClass type : classes) {
            if (type.isAnnotatedWith(PreAuthorize.class)) {
                used.addAll(keysIn(type.getAnnotationOfType(PreAuthorize.class).value()));
            }
            for (JavaMethod method : type.getMethods()) {
                if (method.isAnnotatedWith(PreAuthorize.class)) {
                    used.addAll(keysIn(method.getAnnotationOfType(PreAuthorize.class).value()));
                }
            }
        }
        assertThat(used).as("the scan found the keys that are in use").contains("audit.view", "pharmacy.dispense");
        assertThat(keysNotIn(catalogue(), used)).isEmpty();
    }

    @Test
    void aTypoedKeyWouldBeCaught() {
        Set<String> used = keysIn("hasPermission(null, 'audit.veiw') and hasPermission(null, 'patient.view')");
        assertThat(used).containsExactlyInAnyOrder("audit.veiw", "patient.view");
        assertThat(keysNotIn(catalogue(), used)).isEqualTo(Set.of("audit.veiw"));
        assertThat(List.copyOf(catalogue())).contains("patient.view");
    }
}
