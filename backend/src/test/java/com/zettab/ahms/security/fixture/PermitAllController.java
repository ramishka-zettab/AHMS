package com.zettab.ahms.security.fixture;

import com.zettab.ahms.security.SignedInEndpoint;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Deliberately guarded with an expression that checks no permission. Not a Spring bean. The architecture test applies
 * its rule to this class to prove that a present but meaningless {@code @PreAuthorize} is still rejected.
 */
public class PermitAllController {

    @GetMapping("/api/v1/fixture/permit-all")
    @PreAuthorize("permitAll()")
    public String open() {
        return "any signed-in user";
    }

    @GetMapping("/api/v1/fixture/marked")
    @SignedInEndpoint
    @PreAuthorize("permitAll()")
    public String marked() {
        return "the marker does not excuse another expression";
    }

    @GetMapping("/api/v1/fixture/mixed")
    @PreAuthorize("hasPermission(null, 'audit.view') or permitAll()")
    public String mixed() {
        return "the second branch lets everyone in";
    }
}
