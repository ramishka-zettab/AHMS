package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-141 done-when: a user with a role built in the role builder reaches only what that role permits. */
class RoleAccessIT extends AuthItSupport {

    private static final String ROLES = "/api/v1/admin/roles";

    private Account account;

    @AfterEach
    void removeTheUserAndTheRole() {
        if (account != null) {
            deleteUser(account.username());
        }
        jdbc.update("DELETE FROM core.role WHERE code LIKE 'CUSTOM\\_%'");
    }

    /** AHMS-139: the screens hide what needs a full grant from a holder of a limited one. */
    @Test
    void theSessionNamesThePermissionsHeldOnlyInLimitedForm() throws Exception {
        String role = "{\"name\":\"Reader " + UUID.randomUUID() + "\",\"grants\":{\"consultation.view\":"
            + "\"LIMITED\",\"patient.view\":\"FULL\"},\"stores\":{},\"lockVersion\":0}";
        HttpResponse<String> created = send("POST", ROLES, role,
            "X-Test-User", "admin-1", "X-Test-Grants", "role.manage:F");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        account = newAccount();
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?)",
            account.id(), json(created).get("id").asLong());

        JsonNode user = signIn(account).get("user");

        assertThat(user.get("limitedPermissions").toString()).isEqualTo("[\"consultation.view\"]");
    }

    @Test
    void aSignedInUserWithANewRoleReachesOnlyWhatItPermits() throws Exception {
        String role = "{\"name\":\"Auditor " + UUID.randomUUID()
            + "\",\"grants\":{\"audit.view\":\"FULL\"},\"stores\":{},\"lockVersion\":0}";
        HttpResponse<String> created = send("POST", ROLES, role,
            "X-Test-User", "admin-1", "X-Test-Grants", "role.manage:F");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        account = newAccount();
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?)",
            account.id(), json(created).get("id").asLong());

        JsonNode session = signIn(account);

        assertThat(session.get("user").get("permissions").toString()).isEqualTo("[\"audit.view\"]");
        assertThat(getAs("/api/v1/audit/events", session).statusCode()).isEqualTo(200);
        assertThat(getAs("/api/v1/admin/settings", session).statusCode()).isEqualTo(403);
        assertThat(getAs("/api/v1/patients/1", session).statusCode()).isEqualTo(403);
        assertThat(getAs(ROLES, session).statusCode()).isEqualTo(403);
    }
}
