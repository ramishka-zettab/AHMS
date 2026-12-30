package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.util.SimpleMethodInvocation;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * SC23 (AHMS-30): every endpoint against every seeded role. {@code security/endpoint-permissions.txt} says which
 * permission each endpoint needs; a new, removed or re-guarded endpoint fails here until that list is changed by hand.
 */
class EndpointRoleMatrixIT extends PostgresIntegrationTest {

    private static final String LIST = "security/endpoint-permissions.txt";
    private static final String OPEN = "OPEN";
    /** {@code @PublicEndpoint}: no permission key. The list says whether sign-in is still needed. */
    private static final String NO_KEY = "NO_KEY";
    private static final String SIGNED_IN = "SIGNED_IN";
    private static final List<String> ROLES = List.of("ADMIN", "RECEPTION", "DOCTOR", "NURSE", "THERAPIST",
        "PHARMACIST", "STORE1_KEEPER", "STORE2_KEEPER", "CASHIER");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Autowired
    JdbcTemplate jdbc;

    /** The application's own, so the decision is the one a request gets. */
    @Autowired
    MethodSecurityExpressionHandler handlerExpressions;

    @Autowired
    PrincipalLoader loader;

    @Value("${local.server.port}")
    int port;

    /** "METHOD /path" of every endpoint of the application (test-only controllers left out). */
    private Map<String, HandlerMethod> endpoints() {
        Map<String, HandlerMethod> found = new TreeMap<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            String type = handler.getBeanType().getName();
            if (!type.startsWith("com.zettab.ahms.") || type.contains(".support.") || type.contains(".fixture.")) {
                return;
            }
            var methods = info.getMethodsCondition().getMethods().stream().map(Enum::name).toList();
            for (String path : info.getPatternValues()) {
                // A mapping with no method answers them all: it must show up too.
                (methods.isEmpty() ? List.of("ANY") : methods)
                    // Two handlers on one line (they differ by consumes or params) would hide one of the guards.
                    .forEach(method -> assertThat(found.put(method + " " + path, handler))
                        .as("two handlers for " + method + " " + path).isNull());
            }
        });
        return found;
    }

    private static String rule(HandlerMethod handler) {
        var method = handler.getMethod();
        var type = handler.getBeanType();
        // The guard first, as Spring Security enforces it whatever markers the class carries.
        PreAuthorize guard = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
        if (guard == null) {
            guard = AnnotatedElementUtils.findMergedAnnotation(type, PreAuthorize.class);
        }
        if (guard != null) {
            return guard.value().equals("isAuthenticated()") ? SIGNED_IN
                : guard.value().replaceAll("^hasPermission\\(null, '(.+)'\\)$", "$1");
        }
        if (AnnotatedElementUtils.hasAnnotation(method, SignedInEndpoint.class)) {
            return SIGNED_IN;
        }
        assertThat(AnnotatedElementUtils.hasAnnotation(method, PublicEndpoint.class)
            || AnnotatedElementUtils.hasAnnotation(type, PublicEndpoint.class)).as("guard of " + handler).isTrue();
        return NO_KEY;
    }

    private static Map<String, String> expected() throws IOException {
        Map<String, String> rules = new TreeMap<>();
        String text = new ClassPathResource(LIST).getContentAsString(StandardCharsets.UTF_8);
        text.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).forEach(line -> {
            String[] part = line.trim().split("\\s+");
            assertThat(rules.put(part[0] + " " + part[1], part[2])).as("listed twice: " + line).isNull();
        });
        return rules;
    }

    @Test
    void everyEndpointIsListedWithThePermissionItNeeds() throws IOException {
        Map<String, String> actual = new TreeMap<>();
        Map<String, String> listed = expected();
        endpoints().forEach((endpoint, handler) -> {
            String rule = rule(handler);
            if (rule.equals(NO_KEY)) {
                rule = SIGNED_IN.equals(listed.get(endpoint)) ? SIGNED_IN : OPEN;
            }
            actual.put(endpoint, rule);
        });

        assertThat(actual).isEqualTo(listed);
    }

    private Authentication signedInAs(String role) {
        long user = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, status) "
            + "VALUES (?, 'Matrix', 'ACTIVE') RETURNING id", Long.class, "m-" + UUID.randomUUID());
        assertThat(jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role "
            + "WHERE code = ?", user, role)).as(role).isEqualTo(1);
        AhmsPrincipal principal = loader.load(user).orElseThrow();
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
    }

    @Test
    void eachSeededRolePassesExactlyTheGuardsItHoldsTheKeyOf() throws IOException {
        var manager = new PreAuthorizeAuthorizationManager();
        manager.setExpressionHandler(handlerExpressions);
        Map<String, HandlerMethod> endpoints = endpoints();
        List<String> wrong = new ArrayList<>();
        List<Long> created = new ArrayList<>();
        Map<Boolean, Integer> decisions = new TreeMap<>();
        try {
            for (String role : ROLES) {
                Authentication auth = signedInAs(role);
                AhmsPrincipal principal = (AhmsPrincipal) auth.getPrincipal();
                created.add(Long.valueOf(principal.userId()));
                Supplier<Authentication> supplier = () -> auth;
                expected().forEach((endpoint, needs) -> {
                    if (needs.equals(OPEN) || needs.equals(SIGNED_IN)) {
                        return;
                    }
                    HandlerMethod handler = endpoints.get(endpoint);
                    Object[] args = new Object[handler.getMethod().getParameterCount()];
                    var call = new SimpleMethodInvocation(handler.getBeanType(), handler.getMethod(), args);
                    var decision = manager.authorize(supplier, call);
                    boolean granted = decision != null && decision.isGranted();
                    decisions.merge(granted, 1, Integer::sum);
                    if (granted != principal.holds(needs)) {
                        wrong.add(role + " " + endpoint + " needs " + needs + " granted=" + granted);
                    }
                });
            }
        } finally {
            // An admin without a password left behind would be seen by other tests that count admins.
            created.forEach(id -> jdbc.update("DELETE FROM core.user_role WHERE user_id = ?", id));
        }
        assertThat(wrong).isEmpty();
        // A check that only ever allows, or only ever refuses, would prove nothing.
        assertThat(decisions).containsKeys(true, false);
    }

    @Test
    void onlyOpenEndpointsAnswerACallerWhoIsNotSignedIn() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        List<String> wrong = new ArrayList<>();
        for (var row : expected().entrySet()) {
            String[] part = row.getKey().split(" ");
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                    + part[1].replaceAll("\\{[^}]+}", "1")))
                .method(part[0], HttpRequest.BodyPublishers.noBody()).build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            // With no body an OPEN endpoint answers 400, not 401: a 401 there means the list is wrong.
            if ((status == 401) == row.getValue().equals(OPEN)) {
                wrong.add(row.getKey() + " -> " + status);
            }
        }
        assertThat(wrong).isEmpty();
    }
}
