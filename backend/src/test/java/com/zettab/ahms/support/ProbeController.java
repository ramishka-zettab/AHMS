package com.zettab.ahms.support;

import com.zettab.ahms.security.ScopeViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-only endpoints for the authorisation tests. Lives only in the test source tree. */
@RestController
@RequestMapping("/api/v1/probe")
public class ProbeController {

    public static final String ROLLBACK_MARKER_USER = "probe-rolled-back";

    private final JdbcTemplate jdbc;

    ProbeController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/dispense")
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    public String dispense() {
        return "ok";
    }

    @GetMapping("/outside-scope")
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    public String outsideScope() {
        throw new ScopeViolationException("store S1 is outside the user's scope");
    }

    /** Writes a row, then refuses: the request transaction rolls back, the refusal audit row must stay. */
    @GetMapping("/outside-scope-in-transaction")
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    @Transactional
    public String outsideScopeInTransaction() {
        jdbc.update("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Probe')", ROLLBACK_MARKER_USER);
        throw new ScopeViolationException("store S1 is outside the user's scope");
    }
}
