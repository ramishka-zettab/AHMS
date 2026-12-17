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
        return isExternal() ? requireThrowawayDatabase(System.getenv(ENV_URL)) : container().getJdbcUrl();
    }

    static String username() {
        return isExternal() ? require(ENV_USER) : container().getUsername();
    }

    static String password() {
        return isExternal() ? require(ENV_PASSWORD) : container().getPassword();
    }

    /** Integration tests run migrations, so refuse any database that is not clearly a throwaway test one. */
    static String requireThrowawayDatabase(String url) {
        String withoutParams = url.split("\\?", 2)[0];
        String name = withoutParams.substring(withoutParams.lastIndexOf('/') + 1);
        if (!name.endsWith("_test")) {
            throw new IllegalStateException(ENV_URL + " must point at a throwaway database whose name ends in _test"
                + " (found '" + name + "')");
        }
        return url;
    }

    private static String require(String name) {
        return requireValue(name, System.getenv(name));
    }

    static String requireValue(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be set (not blank) together with " + ENV_URL);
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
