package com.zettab.ahms.support;

import java.security.SecureRandom;
import java.util.HexFormat;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/** The S3-compatible server of the integration tests: the image and flags of infra/docker-compose.yml. */
public final class TestStorage {

    /** Keep in step with infra/docker-compose.yml. */
    public static final String IMAGE =
        "chrislusf/seaweedfs:4.59@sha256:99e4fa17c0e5e449e75faa67957a6216b4c342f9c5ab868474c25d5f028c3aef";
    public static final String BUCKET = "ahms-test";
    public static final String ACCESS_KEY = random(12);
    public static final String SECRET_KEY = random(24);
    private static final int PORT = 8333;

    private static GenericContainer<?> container;

    private TestStorage() {
    }

    public static synchronized String endpoint() {
        if (container == null) {
            container = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withEnv("AWS_ACCESS_KEY_ID", ACCESS_KEY)
                .withEnv("AWS_SECRET_ACCESS_KEY", SECRET_KEY)
                .withCommand("server", "-s3", "-ip=127.0.0.1", "-ip.bind=127.0.0.1", "-s3.ip.bind=0.0.0.0",
                    "-s3.port.iceberg=0", "-s3.port.lance=0", "-s3.iam=false", "-master.telemetry=false")
                .withExposedPorts(PORT)
                .waitingFor(Wait.forHttp("/healthz").forPort(PORT));
            container.start();   // stopped by Testcontainers when the JVM ends
        }
        return "http://" + container.getHost() + ":" + container.getMappedPort(PORT);
    }

    private static String random(int bytes) {
        byte[] value = new byte[bytes];
        new SecureRandom().nextBytes(value);
        return HexFormat.of().formatHex(value);
    }
}
