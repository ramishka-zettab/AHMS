package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-137 with real sign-in: invite, first password, disable, enable. */
class UserInviteIT extends AuthItSupport {

    private final String email = "invite-" + UUID.randomUUID() + "@ahms137.test";
    private Account admin;

    @AfterEach
    void takeRolesAway() {
        jdbc.update("DELETE FROM core.user_role WHERE user_id IN (SELECT id FROM core.app_user WHERE email = ?)", email);
        if (admin != null) {
            jdbc.update("DELETE FROM core.user_role WHERE user_id = ?", admin.id());
        }
    }

    @Test
    void anInvitedUserSignsInWithTheEmailAndDisablingEndsTheSessionForGood() throws Exception {
        admin = newAccount("ADMIN");
        String bearer = "Bearer " + signIn(admin).get("accessToken").asString();
        long nurse = jdbc.queryForObject("SELECT id FROM core.role WHERE code = 'NURSE'", Long.class);
        JsonNode added = json(send("POST", "/api/v1/admin/users",
            "{\"name\":\"Invited Nurse\",\"email\":\"" + email + "\",\"roleIds\":[" + nurse + "]}",
            "Authorization", bearer));
        String user = "/api/v1/admin/users/" + added.get("user").get("id").asLong();
        String password = newPassword();

        assertThat(post(RESET, Map.of("token", added.get("link").get("token").asString(), "newPassword", password))
            .statusCode()).isEqualTo(204);
        JsonNode session = json(login(email, password));
        assertThat(probe(session)).isEqualTo(404);

        assertThat(send("POST", user + "/disable", "{\"reason\":\"LONG_LEAVE\"}", "Authorization", bearer)
            .statusCode()).isEqualTo(200);
        assertThat(probe(session)).isEqualTo(401);
        assertThat(send("POST", user + "/enable", null, "Authorization", bearer).statusCode()).isEqualTo(200);

        assertThat(probe(session)).isEqualTo(401);
        assertThat(refresh(refreshToken(session)).statusCode()).isEqualTo(401);
        assertThat(login(email, password).statusCode()).isEqualTo(401);
    }
}
