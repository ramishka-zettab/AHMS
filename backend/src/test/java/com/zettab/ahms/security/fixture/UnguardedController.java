package com.zettab.ahms.security.fixture;

import org.springframework.web.bind.annotation.GetMapping;

/**
 * Deliberately unguarded. Not a Spring bean (no stereotype), so it never becomes a live endpoint. The architecture
 * test applies its rule to this package to prove the rule fails on an endpoint without a permission check.
 */
public class UnguardedController {

    @GetMapping("/api/v1/fixture/unguarded")
    public String open() {
        return "no permission check";
    }
}
