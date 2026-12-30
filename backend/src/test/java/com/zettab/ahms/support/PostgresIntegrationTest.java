package com.zettab.ahms.support;

import com.zettab.ahms.sync.SealedCopies;
import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Base class for integration tests: the whole app on a random port, against a real PostgreSQL. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestSecurityConfig.class)
@ExtendWith(DatabaseAvailableCondition.class)
public abstract class PostgresIntegrationTest {

    /** Made up for each run, so no signing key is written in a file. */
    private static final String JWT_SECRET = randomSecret();

    private static final String RECOVERY_KEY = SealedCopies.newPrivateKey();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", TestDatabase::url);
        registry.add("spring.datasource.username", TestDatabase::username);
        registry.add("spring.datasource.password", TestDatabase::password);
        registry.add("ahms.security.jwt-secret", () -> JWT_SECRET);
        registry.add("ahms.sync.recovery.key", () -> RECOVERY_KEY);
        registry.add("ahms.sync.recovery.old-keys", () -> "");
        // A developer's own first-admin variables must not create an account in the test database.
        registry.add("ahms.security.first-admin.username", () -> "");
        registry.add("ahms.security.first-admin.password", () -> "");
    }

    private static String randomSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
