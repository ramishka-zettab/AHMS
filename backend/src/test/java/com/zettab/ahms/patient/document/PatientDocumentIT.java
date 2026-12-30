package com.zettab.ahms.patient.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.zettab.ahms.settings.SettingChange;
import com.zettab.ahms.settings.SettingsAdminService;
import com.zettab.ahms.storage.ObjectStorage;
import com.zettab.ahms.storage.StorageUnavailableException;
import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.support.StorageAvailableCondition;
import com.zettab.ahms.support.TestStorage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-63: upload, list and download links of patient documents, and who may use them. */
@ExtendWith(StorageAvailableCondition.class)
class PatientDocumentIT extends PostgresIntegrationTest {

    private static final String BOTH = "patient.view:F,patient.document.view:F,patient.document.upload:F";
    private static final byte[] PDF = "%PDF-1.7 synthetic test file".getBytes(StandardCharsets.US_ASCII);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("ahms.storage.endpoint", TestStorage::endpoint);
        registry.add("ahms.storage.public-endpoint", () -> "");
        registry.add("ahms.storage.bucket", () -> TestStorage.BUCKET);
        registry.add("ahms.storage.access-key", () -> TestStorage.ACCESS_KEY);
        registry.add("ahms.storage.secret-key", () -> TestStorage.SECRET_KEY);
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoSpyBean
    ObjectStorage storageSpy;

    private String user;
    private long patient;

    @BeforeEach
    void setUp() {
        user = String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Doc Uploader') RETURNING id",
            Long.class, "doc-" + UUID.randomUUID()));
        patient = patient();
        setting("limits.document_max_size", "10");
        setting("security.document_link_validity", "5");
    }

    private long patient() {
        return jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, last_name, sex_code, "
            + "date_of_birth, preferred_language, patient_type_default) VALUES (?, 'Zd', 'Sample', 'F', "
            + "DATE '1980-02-03', 'EN', 'PAYING') RETURNING id", Long.class,
            "D-" + UUID.randomUUID().toString().substring(0, 12));
    }

    /** Through the service, so its cached copy is dropped as it is for an admin's change. */
    @Autowired
    SettingsAdminService settingsAdmin;

    private void setting(String key, String value) {
        var row = jdbc.queryForMap("SELECT value, lock_version FROM core.setting WHERE setting_key = ?", key);
        if (!value.equals(row.get("value"))) {
            settingsAdmin.change(List.of(new SettingChange(key, value, ((Number) row.get("lock_version")).longValue())),
                user, "127.0.0.1");
        }
    }

    private String url(String path) {
        return "http://localhost:" + port + "/api/v1/patients/" + path;
    }

    private HttpResponse<String> send(HttpRequest.Builder request, String grants) throws Exception {
        if (grants != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> upload(long id, String fileName, byte[] content, String grants) throws Exception {
        String boundary = "----ahms" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
            + "\"\r\nContent-Type: text/html\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send(HttpRequest.newBuilder(URI.create(url(id + "/documents")))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())), grants);
    }

    private HttpResponse<String> list(long id, String grants) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(url(id + "/documents"))), grants);
    }

    private HttpResponse<String> link(long id, long document, String grants) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(url(id + "/documents/" + document + "/link")))
            .POST(HttpRequest.BodyPublishers.noBody()), grants);
    }

    private long uploaded(String name, byte[] content) throws Exception {
        HttpResponse<String> response = upload(patient, name, content, BOTH);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body()).get("id").asLong();
    }

    private List<String> audit(long id, String action) {
        return jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE entity = 'patient' "
            + "AND entity_id = ? AND action = ?", String.class, String.valueOf(id), action);
    }

    private long rows() {
        return jdbc.queryForObject("SELECT count(*) FROM patient.patient_document WHERE patient_id = ?",
            Long.class, patient);
    }

    private static void assertRefusedFile(HttpResponse<String> response, String messageKey) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        JsonNode issue = JSON.readTree(response.body()).get("fieldErrors").get(0);
        assertThat(issue.get("field").asString()).isEqualTo("file");
        assertThat(issue.get("messageKey").asString()).isEqualTo(messageKey);
    }

    @Test
    void anUploadIsStoredUnderARandomKeyAndAudited() throws Exception {
        long document = uploaded("Lab report Zd.pdf", PDF);

        var row = jdbc.queryForMap("SELECT * FROM patient.patient_document WHERE id = ?", document);
        assertThat((String) row.get("storage_key")).matches("patient-documents/[0-9a-f-]{36}");
        assertThat(row.get("name")).isEqualTo("Lab report Zd.pdf");
        assertThat(row.get("content_type")).isEqualTo("application/pdf");
        assertThat(row.get("size_bytes")).isEqualTo((long) PDF.length);
        assertThat(audit(patient, "PATIENT_DOCUMENT_UPLOADED")).singleElement().asString()
            .contains("application/pdf").doesNotContain("Lab report", (String) row.get("storage_key"));
        assertThat(jdbc.queryForObject("SELECT after_hash FROM audit.audit_event WHERE entity_id = ? AND action = "
            + "'PATIENT_DOCUMENT_UPLOADED'", String.class, String.valueOf(patient))).matches("[0-9a-f]{64}");
    }

    @Test
    void theListShowsNameDateUploaderAndSizeButNeverTheStorageKey() throws Exception {
        long first = uploaded("first.pdf", PDF);
        long second = uploaded("second.pdf", PDF);

        HttpResponse<String> response = list(patient, BOTH);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("maxSizeMb").asInt()).isEqualTo(10);
        JsonNode items = body.get("documents").get("items");
        assertThat(items.get(0).get("id").asLong()).isEqualTo(second);
        assertThat(items.get(1).get("id").asLong()).isEqualTo(first);
        assertThat(items.get(0).get("uploadedBy").asString()).isEqualTo("Doc Uploader");
        assertThat(items.get(0).get("sizeBytes").asInt()).isEqualTo(PDF.length);
        assertThat(response.body()).doesNotContain("patient-documents");
        assertThat(audit(patient, "PATIENT_RECORD_VIEWED")).singleElement().asString().contains("documents");
    }

    @Test
    void theLinkDownloadsTheFileAndIsAudited() throws Exception {
        long document = uploaded("scan.pdf", PDF);

        HttpResponse<String> response = link(patient, document, BOTH);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("cache-control").orElse("")).contains("no-store");
        String target = JSON.readTree(response.body()).get("url").asString();
        assertThat(target).contains("X-Amz-Expires=300").doesNotContain("scan.pdf");
        HttpResponse<byte[]> file = HttpClient.newHttpClient()
            .send(HttpRequest.newBuilder(URI.create(target)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(file.body()).isEqualTo(PDF);
        assertThat(file.headers().firstValue("content-disposition"))
            .contains("attachment; filename=\"document-" + document + ".pdf\"");
        assertThat(audit(patient, "PATIENT_DOCUMENT_LINK_ISSUED")).singleElement().asString()
            .contains(String.valueOf(document)).doesNotContain("X-Amz", "http");
    }

    @Test
    void theLinkLifetimeFollowsTheSetting() throws Exception {
        long document = uploaded("scan.pdf", PDF);
        setting("security.document_link_validity", "1");

        assertThat(JSON.readTree(link(patient, document, BOTH).body()).get("url").asString())
            .contains("X-Amz-Expires=60");
    }

    @Test
    void anotherPatientsDocumentIsNotFoundAndNothingIsIssued() throws Exception {
        long document = uploaded("scan.pdf", PDF);
        long other = patient();

        assertThat(link(other, document, BOTH).statusCode()).isEqualTo(404);
        assertThat(audit(other, "PATIENT_DOCUMENT_LINK_ISSUED")).isEmpty();
        assertThat(link(999_999_999L, document, BOTH).statusCode()).isEqualTo(404);
        assertThat(list(999_999_999L, BOTH).statusCode()).isEqualTo(404);
        assertThat(upload(999_999_999L, "a.pdf", PDF, BOTH).statusCode()).isEqualTo(404);
    }

    @Test
    void theContentDecidesTheTypeNotTheName() throws Exception {
        assertRefusedFile(upload(patient, "report.pdf", "<html></html>".getBytes(StandardCharsets.US_ASCII), BOTH),
            "validation.DocumentType");
        assertRefusedFile(upload(patient, "empty.pdf", new byte[0], BOTH), "validation.NotEmpty");
        assertThat(rows()).isZero();
        assertThat(upload(patient, "wrong-extension.exe", PDF, BOTH).statusCode()).isEqualTo(201);
    }

    @Test
    void theSizeLimitIsTheSetting() throws Exception {
        setting("limits.document_max_size", "1");
        byte[] exact = new byte[1024 * 1024];
        System.arraycopy(PDF, 0, exact, 0, PDF.length);
        byte[] over = new byte[exact.length + 1];
        System.arraycopy(PDF, 0, over, 0, PDF.length);

        assertRefusedFile(upload(patient, "big.pdf", over, BOTH), "validation.DocumentTooLarge");
        assertThat(upload(patient, "fits.pdf", exact, BOTH).statusCode()).isEqualTo(201);
    }

    @Test
    void aRequestOverTheServersOwnLimitIs413() throws Exception {
        byte[] huge = new byte[20 * 1024 * 1024 + 1];

        assertThat(upload(patient, "huge.pdf", huge, BOTH).statusCode()).isEqualTo(413);
    }

    @Test
    void eachActionNeedsItsKeyAndAFullPatientView() throws Exception {
        long document = uploaded("scan.pdf", PDF);

        assertThat(list(patient, null).statusCode()).isEqualTo(401);
        assertThat(link(patient, document, null).statusCode()).isEqualTo(401);
        assertThat(upload(patient, "a.pdf", PDF, null).statusCode()).isEqualTo(401);
        // A nurse: full patient view, neither document key.
        assertThat(list(patient, "patient.view:F").statusCode()).isEqualTo(403);
        assertThat(link(patient, document, "patient.view:F").statusCode()).isEqualTo(403);
        assertThat(upload(patient, "a.pdf", PDF, "patient.view:F,patient.document.view:F").statusCode())
            .isEqualTo(403);
        for (String grants : List.of("patient.view:L,patient.document.view:F,patient.document.upload:F",
                "patient.document.view:F,patient.document.upload:F",
                "patient.view:F,patient.document.view:L,patient.document.upload:L")) {
            assertThat(list(patient, grants).statusCode()).as(grants).isEqualTo(403);
            assertThat(link(patient, document, grants).statusCode()).as(grants).isEqualTo(403);
            assertThat(upload(patient, "a.pdf", PDF, grants).statusCode()).as(grants).isEqualTo(403);
        }
        assertThat(rows()).isEqualTo(1);
        assertThat(audit(patient, "PATIENT_DOCUMENT_LINK_ISSUED")).isEmpty();
    }

    @Test
    void unavailableStorageIs503AndNothingIsRecorded() throws Exception {
        long document = uploaded("scan.pdf", PDF);
        doThrow(StorageUnavailableException.class).when(storageSpy).put(any(), any(), any());
        doThrow(StorageUnavailableException.class).when(storageSpy).presignGet(any(), any(), any());

        assertThat(upload(patient, "a.pdf", PDF, BOTH).statusCode()).isEqualTo(503);
        assertThat(link(patient, document, BOTH).statusCode()).isEqualTo(503);

        assertThat(rows()).isEqualTo(1);
        assertThat(audit(patient, "PATIENT_DOCUMENT_UPLOADED")).hasSize(1);
        assertThat(audit(patient, "PATIENT_DOCUMENT_LINK_ISSUED")).isEmpty();
    }
}
