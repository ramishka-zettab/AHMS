package com.zettab.ahms.support;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Where integration tests get PostgreSQL from.
 * <ol>
 *   <li>If {@value #ENV_URL} is set, an existing PostgreSQL (use a dedicated, throwaway database such as ahms_test).</li>
 *   <li>Otherwise a Testcontainers PostgreSQL, the version pinned in ADR-0001.</li>
 * </ol>
 */
final class TestDatabase {

    static final String ENV_URL = "AHMS_TEST_DB_URL";
    static final String ENV_USER = "AHMS_TEST_DB_USER";
    static final String ENV_PASSWORD = "AHMS_TEST_DB_PASSWORD";
    static final String IMAGE = "postgres:18.7";   // keep in step with ADR-0001

    private static PostgreSQLContainer container;

    private TestDatabase() { }

    static boolean isExternal() {
        String url = System.getenv(ENV_URL);
        return url != null && !url.isBlank();
    }

    static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    static String url() {
        return isExternal() ? System.getenv(ENV_URL) : container().getJdbcUrl();
    }

    static String username() {
        return isExternal() ? require(ENV_USER) : container().getUsername();
    }

    static String password() {
        return isExternal() ? require(ENV_PASSWORD) : container().getPassword();
    }

    private static String require(String name) {
        String value = System.getenv(name);
        if (value == null) {
            throw new IllegalStateException(name + " must be set together with " + ENV_URL);
        }
        return value;
    }

    private static synchronized PostgreSQLContainer container() {
        if (container == null) {
            container = new PostgreSQLContainer(IMAGE);
            container.start();   // stopped by Testcontainers when the JVM ends
        }
        return container;
    }
}
