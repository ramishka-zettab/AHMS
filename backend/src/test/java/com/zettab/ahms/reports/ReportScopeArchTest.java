package com.zettab.ahms.reports;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

/** A report definition gets no way to run SQL itself, so it cannot skip the runner's scope filter (AHMS-146). */
class ReportScopeArchTest {

    private static final String[] DATABASE = {"org.springframework.jdbc..", "javax.sql..", "jakarta.persistence.."};

    private static final ArchRule DEFINITIONS_DO_NOT_QUERY = noClasses()
        .that().implement(ReportDefinition.class)
        .should().dependOnClassesThat().resideInAnyPackage(DATABASE);

    private static JavaClasses production() {
        return new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.zettab.ahms");
    }

    @Test
    void noDefinitionTouchesTheDatabase() {
        DEFINITIONS_DO_NOT_QUERY.check(production());
    }

    @Test
    void theRuleCatchesADefinitionThatDoes() {
        JavaClasses fixture = new ClassFileImporter().importPackages("com.zettab.ahms.reports.fixture");
        assertThatThrownBy(() -> DEFINITIONS_DO_NOT_QUERY.check(fixture)).isInstanceOf(AssertionError.class);
    }

    @Test
    void inTheFrameworkOnlyTheRunnerQueries() {
        noClasses().that().resideInAPackage("com.zettab.ahms.reports..").and()
            .doNotHaveFullyQualifiedName("com.zettab.ahms.reports.ReportRunner")
            .should().dependOnClassesThat().resideInAnyPackage(DATABASE)
            .check(production());
    }

    @Test
    void onlyTheFrameworkUsesJasperReports() {
        noClasses().that().resideOutsideOfPackage("com.zettab.ahms.reports..")
            .should().dependOnClassesThat().resideInAPackage("net.sf.jasperreports..")
            .check(production());
    }
}
