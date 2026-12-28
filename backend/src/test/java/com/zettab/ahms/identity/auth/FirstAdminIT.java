package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-123: the first admin from the environment. Other tests' admins are put aside and put back. */
class FirstAdminIT extends AuthItSupport {

    private static final String ADMINS = "SELECT ur.user_id, ur.role_id FROM core.user_role ur JOIN core.role r "
        + "ON r.id = ur.role_id WHERE r.code = 'ADMIN'";

    @Autowired
    FirstAdmin firstAdmin;

    @Autowired
    TransactionTemplate tx;

    private final List<String> created = new ArrayList<>();
    private List<Map<String, Object>> admins;

    @BeforeEach
    void noAdmins() {
        admins = jdbc.queryForList(ADMINS);
        jdbc.update("DELETE FROM core.user_role WHERE role_id = (SELECT id FROM core.role WHERE code = 'ADMIN')");
    }

    @AfterEach
    void restoreAdmins() {
        created.forEach(name -> jdbc.update("DELETE FROM core.app_user WHERE lower(username) = lower(?)", name));
        admins.forEach(row -> jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?) "
            + "ON CONFLICT DO NOTHING", row.get("user_id"), row.get("role_id")));
    }

    private String name() {
        String name = "first-" + UUID.randomUUID();
        created.add(name);
        return name;
    }

    private int adminCount() {
        return jdbc.queryForList(ADMINS).size();
    }

    private int users(String username) {
        return jdbc.queryForObject("SELECT count(*) FROM core.app_user WHERE lower(username) = lower(?)",
            Integer.class, username);
    }

    @Test
    void createsAnAdminWhoCanSignIn() throws Exception {
        String username = name();
        String password = newPassword();
        firstAdmin.create("  " + username + " ", password);

        assertThat(login(username, password).body()).contains("\"code\":\"ADMIN\"").contains("user.manage");
        long id = jdbc.queryForObject("SELECT id FROM core.app_user WHERE username = ?", Long.class, username);
        assertThat(storedHash(id)).startsWith("$argon2id$").doesNotContain(password);
        assertThat(actions(id)).containsExactly("FIRST_ADMIN_CREATED", "LOGIN_SUCCEEDED");
        assertThat(auditRows(id).getFirst()).containsEntry("user_id", "system");
    }

    @Test
    void blankValuesMeanOff() {
        firstAdmin.create("", "");
        firstAdmin.create("  ", " ");
        firstAdmin.create(null, null);
        assertThat(adminCount()).isZero();
    }

    @Test
    void onlyOneOfTheTwoStopsTheStart() {
        String password = newPassword();
        assertThatThrownBy(() -> firstAdmin.create("", password)).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("FIRST_ADMIN_USERNAME").hasMessageNotContaining(password);
        assertThatThrownBy(() -> firstAdmin.create(name(), "")).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("FIRST_ADMIN_PASSWORD");
    }

    @Test
    void aPasswordThatBreaksThePolicyStopsTheStartWithoutShowingIt() {
        for (String password : List.of("Zq9-short", "Zq9-".repeat(51))) {
            assertThatThrownBy(() -> firstAdmin.create(name(), password)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIRST_ADMIN_PASSWORD").hasMessageNotContaining("Zq9");
        }
        assertThatThrownBy(() -> firstAdmin.create("u".repeat(101), newPassword()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("FIRST_ADMIN_USERNAME");
        assertThat(adminCount()).isZero();
    }

    @Test
    void doesNothingWhenAnyUserHoldsAdmin() {
        newAccount("ADMIN");
        String username = name();
        firstAdmin.create(username, newPassword());
        firstAdmin.create(username, "short");
        assertThat(users(username)).isZero();
    }

    @Test
    void neverPromotesAnExistingAccount() {
        Account account = newAccount();
        assertThatThrownBy(() -> firstAdmin.create(account.username().toUpperCase(), newPassword()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("FIRST_ADMIN_USERNAME");
        assertThat(adminCount()).isZero();
    }

    @Test
    void twoInstancesStartingAtOnceMakeOneAdmin() throws Exception {
        String username = name();
        String password = newPassword();
        assertThat(LoginIT.together(4, () -> {
            firstAdmin.create(username, password);
            return 0;
        })).hasSize(4);
        assertThat(users(username)).isEqualTo(1);
        assertThat(adminCount()).isEqualTo(1);
    }
}
