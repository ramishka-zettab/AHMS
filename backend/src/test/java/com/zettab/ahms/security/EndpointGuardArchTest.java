package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import java.lang.annotation.Annotation;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Every web endpoint needs a permission check, so a forgotten one fails the build. The test tree is scanned too,
 * which covers the test-only probe controller. The {@code fixture} package holds a deliberately unguarded
 * controller and is excluded from the real rule.
 */
class EndpointGuardArchTest {

    private static final String ROOT = "com.zettab.ahms";
    private static final String FIXTURE = "com.zettab.ahms.security.fixture";
    private static final List<Class<? extends Annotation>> MAPPINGS = List.of(
        RequestMapping.class, GetMapping.class, PostMapping.class, PutMapping.class, DeleteMapping.class,
        PatchMapping.class);

    /** The only accepted form: one permission key, nothing else in the expression. */
    private static final Pattern PERMISSION_CHECK = Pattern.compile("hasPermission\\(\\s*null\\s*,\\s*'[^']+'\\s*\\)");

    private static final ArchRule EVERY_ENDPOINT_IS_GUARDED = ArchRuleDefinition.methods()
        .that(DescribedPredicate.describe("are web endpoints", EndpointGuardArchTest::isEndpoint))
        .should(new ArchCondition<JavaMethod>(
            "be marked @PublicEndpoint or @SignedInEndpoint, or carry @PreAuthorize(\"hasPermission(null, '<key>')\") on the method or its class") {
            @Override
            public void check(JavaMethod method, com.tngtech.archunit.lang.ConditionEvents events) {
                if (method.isAnnotatedWith(PublicEndpoint.class) || method.getOwner().isAnnotatedWith(PublicEndpoint.class)) {
                    return;
                }
                // Own-account endpoints: any signed-in user (AHMS-258).
                if (method.isAnnotatedWith(SignedInEndpoint.class) && !method.isAnnotatedWith(PreAuthorize.class)) {
                    return;
                }
                // A method-level annotation replaces the class-level one, as Spring Security does.
                PreAuthorize effective = method.isAnnotatedWith(PreAuthorize.class)
                    ? method.getAnnotationOfType(PreAuthorize.class)
                    : method.getOwner().isAnnotatedWith(PreAuthorize.class)
                        ? method.getOwner().getAnnotationOfType(PreAuthorize.class) : null;
                if (effective == null) {
                    events.add(com.tngtech.archunit.lang.SimpleConditionEvent.violated(method,
                        method.getFullName() + " has no permission check"));
                } else if (!PERMISSION_CHECK.matcher(effective.value().trim()).matches()) {
                    events.add(com.tngtech.archunit.lang.SimpleConditionEvent.violated(method,
                        method.getFullName() + " has @PreAuthorize(\"" + effective.value()
                            + "\"), which is not a single hasPermission(null, '<key>') check"));
                }
            }
        });

    private static boolean isEndpoint(JavaMethod method) {
        return MAPPINGS.stream().anyMatch(method::isAnnotatedWith);
    }

    @Test
    void everyEndpointMethodIsGuarded() {
        JavaClasses classes = new ClassFileImporter()
            .withImportOption(location -> !location.contains("/security/fixture/"))
            .importPackages(ROOT);
        EVERY_ENDPOINT_IS_GUARDED.check(classes);
    }

    @Test
    void theRuleFailsOnAnUnguardedController() {
        JavaClasses fixture = new ClassFileImporter().importPackages(FIXTURE);
        assertThatThrownBy(() -> EVERY_ENDPOINT_IS_GUARDED.check(fixture))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("UnguardedController.open")
            .hasMessageContaining("has no permission check");
    }

    @Test
    void theRuleFailsWhenThePreAuthorizeExpressionChecksNoPermission() {
        JavaClasses fixture = new ClassFileImporter().importPackages(FIXTURE);
        assertThatThrownBy(() -> EVERY_ENDPOINT_IS_GUARDED.check(fixture))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("PermitAllController.open")
            .hasMessageContaining("PermitAllController.mixed")
            .hasMessageContaining("PermitAllController.marked");
    }

    /** The marker skips the permission check, so each use is listed here. Adding one is a human decision. */
    @Test
    void onlyTheListedMethodsUseTheSignedInMarker() {
        List<String> marked = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages(ROOT).stream()
            .flatMap(type -> type.getMethods().stream())
            .filter(method -> method.isAnnotatedWith(SignedInEndpoint.class))
            .map(method -> method.getOwner().getSimpleName() + "." + method.getName())
            .toList();
        assertThat(marked).containsExactly("AccountController.changePassword");
    }
}
