package com.zettab.ahms.support;

import com.zettab.ahms.security.AhmsAuthentication;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.RequestAuthenticator;
import com.zettab.ahms.security.ScopeLevel;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.Authentication;

/**
 * Test-only sign-in, never on the production class path. Headers: {@code X-Test-User} (user id, required),
 * {@code X-Test-Grants} ({@code key:F,key:L}, F full and L limited), {@code X-Test-Stores}
 * ({@code S1:FULL,S2:VIEW}) and {@code X-Test-Wards} ({@code W1,W2}).
 */
public class HeaderRequestAuthenticator implements RequestAuthenticator {

    public static final String USER = "X-Test-User";
    public static final String GRANTS = "X-Test-Grants";
    public static final String STORES = "X-Test-Stores";
    public static final String WARDS = "X-Test-Wards";

    @Override
    public Optional<Authentication> authenticate(HttpServletRequest request) {
        String user = request.getHeader(USER);
        if (user == null || user.isBlank()) {
            return Optional.empty();
        }
        Map<String, Boolean> grants = new HashMap<>();
        for (String pair : items(request.getHeader(GRANTS))) {
            String[] parts = pair.split(":");
            grants.put(parts[0], "L".equals(parts[1]));
        }
        Map<String, ScopeLevel> stores = new HashMap<>();
        for (String pair : items(request.getHeader(STORES))) {
            String[] parts = pair.split(":");
            stores.put(parts[0], ScopeLevel.valueOf(parts[1]));
        }
        Set<String> wards = new HashSet<>(Arrays.asList(items(request.getHeader(WARDS))));
        return Optional.of(new AhmsAuthentication(new AhmsPrincipal(user, grants, stores, wards)));
    }

    private static String[] items(String header) {
        return header == null || header.isBlank() ? new String[0] : header.split(",");
    }
}
