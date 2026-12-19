#!/usr/bin/env bash
# ADR-0001 backend check (AHMS-22).
# Builds a throwaway Maven project with the versions pinned in
# docs/decisions/ADR-0001-stack.md and runs one test that needs
# Flyway, springdoc-openapi, JasperReports and Testcontainers together.
#
# Needs: JDK 21, Maven 3.9+, Docker running (run it inside WSL2).
# Usage: scripts/adr-0001-backend-check.sh
# Writes nothing into the repository; the project lives in a temp folder. It does use
# the Maven cache (~/.m2) and pulls the postgres image, and keeps the temp project on failure.
set -euo pipefail

# Keep these versions in step with the table in docs/decisions/ADR-0001-stack.md.
SPRING_BOOT=4.2.0
SPRINGDOC=3.3.0
JASPERREPORTS=7.0.8
POSTGRES_IMAGE=postgres:18.7

for tool in java mvn docker; do
  command -v "$tool" >/dev/null || { echo "Missing tool: $tool" >&2; exit 2; }
done
docker info >/dev/null 2>&1 || { echo "Docker is not running" >&2; exit 2; }
MVN_OUT="$(mvn -v 2>&1)"
MVN_VER="$(sed -nE '1s/.*Apache Maven ([0-9]+)\.([0-9]+).*/\1 \2/p' <<<"$MVN_OUT")"
read -r MVN_MAJOR MVN_MINOR <<<"$MVN_VER"
{ [ "${MVN_MAJOR:-0}" -gt 3 ] || { [ "${MVN_MAJOR:-0}" -eq 3 ] && [ "${MVN_MINOR:-0}" -ge 9 ]; }; } || { echo "Maven 3.9+ is required:" >&2; echo "$MVN_OUT" | head -1 >&2; exit 2; }
# Maven builds with the JDK it reports (JAVA_HOME), which can differ from `java` on PATH.
grep -qE '^Java version: 21([.,[:space:]]|$)' <<<"$MVN_OUT" || { echo "JDK 21 is required for Maven (check JAVA_HOME):" >&2; grep -E '^(Java version|Maven home)' <<<"$MVN_OUT" >&2; exit 2; }

# The four pins above must match the ADR table. Versions the Spring Boot BOM manages
# (Flyway, Testcontainers, JDBC driver) are not compared here.
ADR="$(dirname "${BASH_SOURCE[0]}")/../docs/decisions/ADR-0001-stack.md"
adr_pin() { grep -F "| $1" "$ADR" | grep -qF "| $2 |" || { echo "ADR-0001 does not list $1 at version $2; update the script or the ADR" >&2; exit 2; }; }
adr_pin "Spring Boot |" "$SPRING_BOOT"
adr_pin "springdoc-openapi (" "$SPRINGDOC"
adr_pin "JasperReports |" "$JASPERREPORTS"
adr_pin "PostgreSQL (server) |" "${POSTGRES_IMAGE#postgres:}"

WORK="$(mktemp -d)"
trap 'status=$?; if [ "$status" -eq 0 ]; then rm -rf "$WORK"; else echo "Check failed. The project is kept in $WORK (see target/surefire-reports)" >&2; fi' EXIT
PKG=com/zettab/ahms/check
mkdir -p "$WORK/src/main/java/$PKG" "$WORK/src/main/resources/db/migration" "$WORK/src/test/java/$PKG"

cat > "$WORK/pom.xml" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>${SPRING_BOOT}</version>
  </parent>
  <groupId>com.zettab.ahms</groupId>
  <artifactId>adr-0001-check</artifactId>
  <version>0.0.0</version>
  <properties><java.version>21</java.version></properties>
  <dependencies>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-webmvc</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-jdbc</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-flyway</artifactId></dependency>
    <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-database-postgresql</artifactId></dependency>
    <dependency><groupId>org.postgresql</groupId><artifactId>postgresql</artifactId><scope>runtime</scope></dependency>
    <dependency><groupId>org.springdoc</groupId><artifactId>springdoc-openapi-starter-webmvc-ui</artifactId><version>${SPRINGDOC}</version></dependency>
    <dependency><groupId>net.sf.jasperreports</groupId><artifactId>jasperreports</artifactId><version>${JASPERREPORTS}</version></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.testcontainers</groupId><artifactId>testcontainers-junit-jupiter</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.testcontainers</groupId><artifactId>testcontainers-postgresql</artifactId><scope>test</scope></dependency>
  </dependencies>
  <build>
    <plugins>
      <plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin>
    </plugins>
  </build>
</project>
EOF

cat > "$WORK/src/main/java/$PKG/CheckApplication.java" <<'EOF'
package com.zettab.ahms.check;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class CheckApplication {
    public static void main(String[] args) {
        SpringApplication.run(CheckApplication.class, args);
    }
}
EOF

cat > "$WORK/src/main/java/$PKG/PingController.java" <<'EOF'
package com.zettab.ahms.check;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PingController {
    @GetMapping("/ping")
    String ping() {
        return "ok";
    }
}
EOF

cat > "$WORK/src/main/resources/db/migration/V1__baseline.sql" <<'EOF'
CREATE TABLE ahms_check (id integer PRIMARY KEY);
EOF

cat > "$WORK/src/test/java/$PKG/StackCheckTest.java" <<EOF
package com.zettab.ahms.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StackCheckTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("${POSTGRES_IMAGE}");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired JdbcTemplate jdbc;
    @Value("\${local.server.port}") int port;

    @Test
    void flywayAppliedTheBaselineMigration() {
        Integer applied = jdbc.queryForObject(
            "SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class);
        assertThat(applied).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ahms_check", Integer.class)).isZero();
    }

    @Test
    void springdocServesTheOpenApiDocument() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs")).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("/ping");
    }

    @Test
    void jasperReportsClassesLoad() throws Exception {
        assertThat(Class.forName("net.sf.jasperreports.engine.JasperCompileManager")).isNotNull();
    }
}
EOF

echo "Running: Spring Boot ${SPRING_BOOT}, springdoc ${SPRINGDOC}, JasperReports ${JASPERREPORTS}, ${POSTGRES_IMAGE}"
cd "$WORK"
mvn -B -ntp verify
echo "ADR-0001 backend check PASSED"
