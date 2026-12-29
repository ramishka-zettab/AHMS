package com.zettab.ahms.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Secure by default: every request needs a signed-in user except health and the API documents. Stateless, no basic
 * auth, no form login and no generated password. Who is signed in is decided by the {@link RequestAuthenticator} beans.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    static final String UNAUTHORIZED_CODE = "UNAUTHORIZED";
    static final String UNAUTHORIZED_KEY = "error.http.401";
    static final String FORBIDDEN_CODE = "FORBIDDEN";
    static final String FORBIDDEN_KEY = "error.http.403";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, List<RequestAuthenticator> authenticators,
            ApiErrorWriter errors, AccessRefusals refusals) throws Exception {
        http
            // Token API with no cookies or servlet sessions: tokens travel in a header or body (AHMS-123), so there
            // is no ambient credential to forge a request with.
            .csrf(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health", "/actuator/health/**", "/v3/api-docs", "/v3/api-docs/**",
                    "/swagger-ui.html", "/swagger-ui/**").permitAll()
                // Signing in: the password or token in the body is the credential (AHMS-123).
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/refresh",
                    "/api/v1/auth/lock", "/api/v1/auth/logout", "/api/v1/auth/password-reset").permitAll()
                .anyRequest().authenticated())
            .addFilterBefore(new AuthenticatorFilter(authenticators), AnonymousAuthenticationFilter.class)
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) -> errors.write(req, res, HttpStatus.UNAUTHORIZED,
                    UNAUTHORIZED_CODE, UNAUTHORIZED_KEY))
                .accessDeniedHandler((req, res, ex) -> {
                    refusals.record(req, ex);
                    errors.write(req, res, HttpStatus.FORBIDDEN, FORBIDDEN_CODE, FORBIDDEN_KEY);
                }))
            .anonymous(Customizer.withDefaults());
        return http.build();
    }

    /** Makes {@code hasPermission(null, '<key>')} in {@code @PreAuthorize} ask {@link AhmsPermissionEvaluator}. */
    @Bean
    static MethodSecurityExpressionHandler methodSecurityExpressionHandler() {
        DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
        handler.setPermissionEvaluator(new AhmsPermissionEvaluator());
        return handler;
    }

    /**
     * Passwords are checked by the sign-in endpoint, not on this chain. Declaring a manager that refuses everything
     * stops Spring Boot from creating its default user with a generated password.
     */
    @Bean
    AuthenticationManager noPasswordOnTheFilterChain() {
        return authentication -> {
            throw new AuthenticationServiceException("password sign-in is not available here");
        };
    }

    /** Asks every {@link RequestAuthenticator}; the first one that recognises the request signs it in. */
    private static final class AuthenticatorFilter extends OncePerRequestFilter {

        private final List<RequestAuthenticator> authenticators;

        AuthenticatorFilter(List<RequestAuthenticator> authenticators) {
            this.authenticators = authenticators;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            for (RequestAuthenticator authenticator : authenticators) {
                Optional<Authentication> found = authenticator.authenticate(request);
                if (found.isPresent()) {
                    SecurityContextHolder.getContext().setAuthentication(found.get());
                    break;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
