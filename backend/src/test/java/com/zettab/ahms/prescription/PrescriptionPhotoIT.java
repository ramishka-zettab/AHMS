package com.zettab.ahms.prescription;

import static com.zettab.ahms.prescription.PrescriptionFixtures.medicine;
import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.support.StorageAvailableCondition;
import com.zettab.ahms.support.TestStorage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-116: the photo of the paper prescription, with synthetic data only. */
@ExtendWith(StorageAvailableCondition.class)
class PrescriptionPhotoIT extends PostgresIntegrationTest {

    private static final String PHARMACIST = "prescription.enter:F,prescription.verify:F,pharmacy.dispense:F";
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3};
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

    private final HttpClient http = HttpClient.newHttpClient();
    private String user;
    private long patient;
    private long id;

    @BeforeEach
    void setUp() throws Exception {
        user = String.valueOf(PrescriptionFixtures.user(jdbc));
        long doctor = PrescriptionFixtures.doctor(jdbc, true);
        patient = PrescriptionFixtures.patient(jdbc);
        long visit = PrescriptionFixtures.visit(jdbc, patient, doctor,
            LocalDate.now(NumberSequenceService.HOSPITAL_ZONE));
        Map<String, Object> body = Map.of("entryKey", UUID.randomUUID().toString(), "visitId", visit,
            "doctorId", doctor, "noPaperNumber", true, "checked", true, "lines",
            List.of(Map.of("itemId", medicine(jdbc, false), "dose", "10 g", "days", 5, "qty", 50)));
        HttpResponse<String> saved = send(json("", body), PHARMACIST);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(201);
        id = JSON.readTree(saved.body()).get("id").asLong();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/prescriptions" + path));
    }

    private HttpRequest.Builder json(String path, Object body) {
        return request(path).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
    }

    private HttpResponse<String> send(HttpRequest.Builder request, String grants) throws Exception {
        if (grants != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> upload(long prescription, byte[] content, String grants) throws Exception {
        String boundary = "----ahms" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"paper.jpg\""
            + "\r\nContent-Type: text/html\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send(request("/" + prescription + "/photo")
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())), grants);
    }

    private HttpResponse<String> link(long prescription, String grants) throws Exception {
        return send(request("/" + prescription + "/photo/link").POST(HttpRequest.BodyPublishers.noBody()), grants);
    }

    private boolean queuedWithPhoto() throws Exception {
        HttpResponse<String> response = send(request("/" + id), PHARMACIST);
        return JSON.readTree(response.body()).get("header").get("hasPhoto").asBoolean();
    }

    private long photos() {
        return jdbc.queryForObject("SELECT count(*) FROM clinical.prescription_photo WHERE prescription_id = ?",
            Long.class, id);
    }

    @Test
    void aPhotoIsAddedAfterSavingAndReadByAShortLink() throws Exception {
        assertThat(queuedWithPhoto()).isFalse();
        assertThat(link(id, PHARMACIST).statusCode()).isEqualTo(404);

        HttpResponse<String> uploaded = upload(id, JPEG, PHARMACIST);
        assertThat(uploaded.statusCode()).as(uploaded.body()).isEqualTo(204);

        assertThat(queuedWithPhoto()).isTrue();
        assertThat(jdbc.queryForMap("SELECT content_type, size_bytes, uploaded_by FROM clinical.prescription_photo "
            + "WHERE prescription_id = ?", id)).containsEntry("content_type", "image/jpeg")
            .containsEntry("size_bytes", (long) JPEG.length).containsEntry("uploaded_by", Long.valueOf(user));
        HttpResponse<String> link = link(id, PHARMACIST);
        assertThat(link.statusCode()).as(link.body()).isEqualTo(200);
        assertThat(link.headers().firstValue("Cache-Control")).hasValue("no-store");
        JsonNode body = JSON.readTree(link.body());
        HttpResponse<byte[]> file = http.send(HttpRequest.newBuilder(URI.create(body.get("url").asString())).build(),
            HttpResponse.BodyHandlers.ofByteArray());
        assertThat(file.body()).isEqualTo(JPEG);
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'prescription' "
            + "AND entity_id = ? ORDER BY id", String.class, String.valueOf(id)))
            .contains("PRESCRIPTION_PHOTO_UPLOADED", "PRESCRIPTION_PHOTO_LINK_ISSUED");
    }

    @Test
    void theLinkGivesTheNewestPhotoAndTheAuditHoldsEachFilesHash() throws Exception {
        byte[] better = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 9, 9};
        assertThat(upload(id, JPEG, PHARMACIST).statusCode()).isEqualTo(204);
        assertThat(upload(id, better, PHARMACIST).statusCode()).isEqualTo(204);

        String url = JSON.readTree(link(id, PHARMACIST).body()).get("url").asString();
        assertThat(http.send(HttpRequest.newBuilder(URI.create(url)).build(),
            HttpResponse.BodyHandlers.ofByteArray()).body()).isEqualTo(better);
        assertThat(jdbc.queryForList("SELECT after_hash FROM audit.audit_event WHERE entity = 'prescription' "
            + "AND entity_id = ? AND action = 'PRESCRIPTION_PHOTO_UPLOADED' ORDER BY id", String.class,
            String.valueOf(id))).containsExactly(sha256(JPEG), sha256(better));
    }

    private static String sha256(byte[] file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
    }

    @Test
    void refusesAFileOverTheSizeLimit() throws Exception {
        int megabytes = Integer.parseInt(jdbc.queryForObject(
            "SELECT value FROM core.setting WHERE setting_key = 'limits.document_max_size'", String.class));
        byte[] tooLarge = new byte[megabytes * 1024 * 1024 + 1];
        System.arraycopy(JPEG, 0, tooLarge, 0, JPEG.length);

        assertThat(upload(id, tooLarge, PHARMACIST).body()).contains("DocumentTooLarge");
        assertThat(photos()).isZero();
    }

    @Test
    void theGeneralDocumentListOfThePatientDoesNotHoldIt() throws Exception {
        assertThat(upload(id, JPEG, PHARMACIST).statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.patient_document WHERE patient_id = ?",
            Long.class, patient)).isZero();
    }

    @Test
    void needsSignInAndAFullGrant() throws Exception {
        assertThat(upload(id, JPEG, null).statusCode()).isEqualTo(401);
        assertThat(upload(id, JPEG, "pharmacy.dispense:F").statusCode()).isEqualTo(403);
        assertThat(upload(id, JPEG, "prescription.enter:L").statusCode()).isEqualTo(403);
        assertThat(link(id, null).statusCode()).isEqualTo(401);
        assertThat(link(id, "prescription.enter:F").statusCode()).isEqualTo(403);
        assertThat(link(id, "pharmacy.dispense:L").statusCode()).isEqualTo(403);
        assertThat(photos()).isZero();
    }

    @Test
    void refusesAnEmptyOrUnknownFileAndAPrescriptionThatIsMissingOrWrong() throws Exception {
        assertThat(upload(id, new byte[0], PHARMACIST).body()).contains("NotEmpty");
        assertThat(upload(id, "<html>".getBytes(StandardCharsets.US_ASCII), PHARMACIST).body())
            .contains("DocumentType");
        assertThat(upload(Long.MAX_VALUE, JPEG, PHARMACIST).statusCode()).isEqualTo(404);
        assertThat(send(json("/" + id + "/entered-in-error", Map.of("reason", "x")), PHARMACIST).statusCode())
            .isEqualTo(204);
        assertThat(upload(id, JPEG, PHARMACIST).statusCode()).isEqualTo(409);
        assertThat(photos()).isZero();
    }
}
