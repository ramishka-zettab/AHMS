package com.zettab.ahms.pharmacy.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.refdata.NewRefItem;
import com.zettab.ahms.refdata.RefItemChange;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** The catalogue endpoints and the import (AHMS-80), with synthetic data only. */
class CatalogueApiIT extends PostgresIntegrationTest {

    private static final String PATH = "/api/v1/pharmacy/items";
    private static final String GRANT = "catalogue.manage:F";
    private static final String HEADER = "name_en,form,rx_only,contains_metal,visha,external_only,bought_unit,"
        + "bought_factor,base_unit,dispensed_unit,cost_price,sale_price,reorder_level";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReferenceDataService referenceData;

    private final HttpClient http = HttpClient.newHttpClient();

    /** The hospital's forms are entered by an admin; these two exist only for the tests. */
    @BeforeEach
    void forms() {
        for (String code : new String[] {"IT_SYRUP", "IT_OIL"}) {
            boolean there = referenceData.find("medicine_form").orElseThrow().items().stream()
                .anyMatch(i -> i.code().equals(code));
            if (!there) {
                referenceData.addItem("medicine_form", new NewRefItem(code, new RefLabels(code, null, null), null),
                    "tester", null);
            }
        }
    }

    private static String unique(String prefix) {
        return prefix + " " + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String item(String name, String form, String extra) {
        return "{\"nameEn\":\"" + name + "\",\"formCode\":\"" + form + "\",\"rxOnly\":false,\"containsMetal\":false,"
            + "\"visha\":false,\"externalOnly\":false,\"boughtUnit\":\"CARTON\",\"boughtFactor\":12,"
            + "\"baseUnit\":\"BOTTLE\",\"dispensedUnit\":\"BOTTLE\",\"costPrice\":100,\"salePrice\":120,"
            + "\"reorderLevel\":5" + extra + "}";
    }

    private static String row(String name) {
        return name + ",it_syrup,NO,NO,NO,NO,CARTON,12,BOTTLE,BOTTLE,100,120,5";
    }

    private HttpResponse<String> send(String method, String path, String user, String grants, String contentType,
            byte[] body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        if (user != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> json(String method, String path, String body) throws Exception {
        return send(method, path, "pharmacist-it", GRANT, "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> read(String path) throws Exception {
        return send("GET", path, "pharmacist-it", GRANT, null, null);
    }

    private HttpResponse<String> upload(String path, String user, String grants, byte[] file) throws Exception {
        String boundary = "it-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"list\"\r\n"
            + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(file);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send("POST", path, user, grants, "multipart/form-data; boundary=" + boundary, body.toByteArray());
    }

    private HttpResponse<String> upload(String path, byte[] file) throws Exception {
        return upload(path, "pharmacist-it", GRANT, file);
    }

    private static byte[] csv(String... lines) {
        return String.join("\n", lines).getBytes(StandardCharsets.UTF_8);
    }

    private static String value(String json, String field) {
        Matcher m = Pattern.compile("\"" + field + "\":\"?([^\",}\\]]*)").matcher(json);
        assertThat(m.find()).as(field + " in " + json).isTrue();
        return m.group(1);
    }

    private long count(String name) {
        return jdbc.queryForObject("SELECT count(*) FROM pharmacy.item WHERE name_en = ?", Long.class, name);
    }

    @Test
    void notSignedInIs401AndOtherKeysOrALimitedGrantAre403() throws Exception {
        assertThat(send("GET", PATH, null, null, null, null).statusCode()).isEqualTo(401);
        String user = "it-" + UUID.randomUUID();
        assertThat(send("GET", PATH, user, "inventory.receive:F", null, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", PATH, user, "catalogue.manage:L", null, null).statusCode()).isEqualTo(403);
        assertThat(upload(PATH + "/import", user, "inventory.receive:F", csv(HEADER)).statusCode()).isEqualTo(403);
        assertThat(upload(PATH + "/import/check", user, "catalogue.manage:L", csv(HEADER)).statusCode())
            .isEqualTo(403);
        assertThat(upload(PATH + "/import", null, null, csv(HEADER)).statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'ACCESS_REFUSED' "
            + "AND user_id = ?", Long.class, user)).isPositive();
    }

    @Test
    void addingAMedicineGivesItACodeAndNoStock() throws Exception {
        String name = unique("Added syrup");
        HttpResponse<String> created = json("POST", PATH, item(name, "IT_SYRUP", ""));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        assertThat(value(created.body(), "code")).matches("MED-\\d{3,}");
        assertThat(value(created.body(), "formLocked")).isEqualTo("false");
        String id = value(created.body(), "id");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pharmacy.lot WHERE item_id = ?::bigint", Long.class, id))
            .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'MEDICINE_ADDED' "
            + "AND entity_id = ?", Long.class, id)).isOne();
        assertThat(read(PATH + "?form=IT_SYRUP&size=100").body()).contains(name);
        assertThat(read(PATH + "?form=IT_OIL&size=100").body()).doesNotContain(name);
    }

    @Test
    void badInputAndATakenNameAreFieldErrors() throws Exception {
        String name = unique("Taken");
        assertThat(json("POST", PATH, item(name, "IT_SYRUP", "")).statusCode()).isEqualTo(201);
        HttpResponse<String> again = json("POST", PATH, item(name.toUpperCase(), "IT_OIL", ""));
        assertThat(again.statusCode()).isEqualTo(400);
        assertThat(again.body()).contains("validation.duplicateName");
        HttpResponse<String> bad = json("POST", PATH, "{}");
        assertThat(bad.statusCode()).isEqualTo(400);
        assertThat(bad.body()).contains("nameEn", "rxOnly", "costPrice");
    }

    @Test
    void aChangeNeedsTheCurrentVersionAndTheFormLocksAfterFirstUse() throws Exception {
        String name = unique("Locked");
        String id = value(json("POST", PATH, item(name, "IT_SYRUP", "")).body(), "id");
        String change = item(name, "IT_OIL", ",\"active\":true,\"lockVersion\":0");
        HttpResponse<String> changed = json("PUT", PATH + "/" + id, change.replace("\"salePrice\":120", "\"salePrice\":150"));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        // The audit row shows that the record changed, and which fields, but holds no values.
        assertThat(jdbc.queryForMap("SELECT before_hash, after_hash, details->>'fields' AS fields FROM audit.audit_event "
            + "WHERE action = 'MEDICINE_CHANGED' AND entity_id = ?", id))
            .satisfies(row -> {
                assertThat((String) row.get("before_hash")).hasSize(64).isNotEqualTo(row.get("after_hash"));
                assertThat((String) row.get("after_hash")).hasSize(64);
                assertThat(row.get("fields")).isEqualTo("formCode,salePrice");
            });
        assertThat(value(changed.body(), "formCode")).isEqualTo("IT_OIL");
        assertThat(json("PUT", PATH + "/" + id, change).statusCode()).isEqualTo(409);

        jdbc.update("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, state, source_type, "
            + "source_id) VALUES (?::bigint, 'PH', 'IT1', DATE '2030-01-31', 'AVAILABLE', 'TEST', '1')", id);
        assertThat(value(read(PATH + "/" + id).body(), "formLocked")).isEqualTo("true");
        HttpResponse<String> locked = json("PUT", PATH + "/" + id,
            item(name, "IT_SYRUP", ",\"active\":true,\"lockVersion\":1"));
        assertThat(locked.statusCode()).isEqualTo(400);
        assertThat(locked.body()).contains("validation.formLocked");
        HttpResponse<String> sameForm = json("PUT", PATH + "/" + id,
            item(name, "IT_OIL", ",\"active\":false,\"lockVersion\":1"));
        assertThat(sameForm.statusCode()).isEqualTo(200);
        assertThat(value(sameForm.body(), "active")).isEqualTo("false");
    }

    @Test
    void anUnknownMedicineIs404() throws Exception {
        assertThat(read(PATH + "/999999999").statusCode()).isEqualTo(404);
    }

    @Test
    void theCheckWritesNothingAndTheImportAddsOnlyTheGoodRows() throws Exception {
        String good = unique("Imported");
        String twice = unique("Twice");
        String formula = unique("Formula");
        byte[] file = csv(HEADER, row(good), row(twice), row(twice.toLowerCase()), row("=" + formula),
            unique("Cheap") + ",IT_SYRUP,NO,NO,NO,maybe,CARTON,12,BOTTLE,BOTTLE,100,99,1e3");

        HttpResponse<String> checked = upload(PATH + "/import/check", file);
        assertThat(checked.statusCode()).as(checked.body()).isEqualTo(200);
        assertThat(value(checked.body(), "rowsRead")).isEqualTo("5");
        assertThat(value(checked.body(), "rowsOk")).isEqualTo("1");
        assertThat(checked.body()).contains("\"row\":3", "\"row\":4", "validation.duplicateInFile",
            "validation.formulaNotAllowed", "validation.yesOrNo", "validation.priceBelowCost", "validation.Digits")
            .doesNotContain(formula);
        assertThat(count(good)).isZero();

        HttpResponse<String> imported = upload(PATH + "/import", file);
        assertThat(value(imported.body(), "imported")).isEqualTo("1");
        assertThat(count(good)).isOne();
        assertThat(count(twice)).isZero();

        HttpResponse<String> second = upload(PATH + "/import", file);
        assertThat(value(second.body(), "imported")).isEqualTo("0");
        assertThat(second.body()).contains("validation.duplicateName");
        assertThat(count(good)).isOne();
    }

    @Test
    void anXlsxListImportsLikeTheCsv() throws Exception {
        String name = unique("From Excel");
        byte[] file;
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("list");
            var header = sheet.createRow(0);
            String[] names = HEADER.split(",");
            for (int c = 0; c < names.length; c++) {
                header.createCell(c).setCellValue(names[c]);
            }
            var data = sheet.createRow(1);
            String[] values = row(name).split(",");
            for (int c = 0; c < values.length; c++) {
                if (values[c].matches("\\d+")) {
                    data.createCell(c).setCellValue(Double.parseDouble(values[c]));
                } else {
                    data.createCell(c).setCellValue(values[c]);
                }
            }
            book.write(out);
            file = out.toByteArray();
        }
        HttpResponse<String> imported = upload(PATH + "/import", file);
        assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
        assertThat(value(imported.body(), "imported")).isEqualTo("1");
        assertThat(count(name)).isOne();
    }

    @Test
    void aFileWithStockColumnsImportsNothing() throws Exception {
        String name = unique("Stocked");
        HttpResponse<String> response = upload(PATH + "/import", csv(HEADER + ",quantity", row(name) + ",40"));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"unknownColumns\":[\"quantity\"]");
        assertThat(value(response.body(), "imported")).isEqualTo("0");
        assertThat(count(name)).isZero();
    }

    @Test
    void aMissingColumnIsNamed() throws Exception {
        HttpResponse<String> response = upload(PATH + "/import/check", csv("name_en", "x"));
        assertThat(response.body()).contains("\"missingColumns\":[\"form\"");
    }

    @Test
    void aMedicineStaysEditableAfterItsFormAndUnitsAreDeactivated() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String form = "IT_OLDFORM_" + suffix;
        String unit = "IT_OLDUNIT_" + suffix;
        referenceData.addItem("medicine_form", new NewRefItem(form, new RefLabels(form, null, null), null), "tester", null);
        referenceData.addItem("stock_unit", new NewRefItem(unit, new RefLabels(unit, null, null), null), "tester", null);
        String name = unique("Old codes");
        String body = item(name, form, ",\"active\":true,\"lockVersion\":0").replace("BOTTLE", unit);
        String id = value(json("POST", PATH, body).body(), "id");
        referenceData.updateItem("medicine_form", form, new RefItemChange(new RefLabels(form, null, null), 10, false),
            "tester", null);
        referenceData.updateItem("stock_unit", unit, new RefItemChange(new RefLabels(unit, null, null), 10, false),
            "tester", null);

        HttpResponse<String> changed = json("PUT", PATH + "/" + id, body.replace("\"salePrice\":120", "\"salePrice\":130"));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        // A new medicine still cannot use them.
        assertThat(json("POST", PATH, body.replace(name, unique("New on old"))).body()).contains("validation.UnknownCode");
    }

    @Test
    void aRowWithMoreCellsThanTheHeaderIsRejected() throws Exception {
        String name = unique("Thousands");
        // An unquoted thousands separator: 1,000 becomes two cells.
        HttpResponse<String> response = upload(PATH + "/import",
            csv(HEADER, name + ",IT_SYRUP,NO,NO,NO,NO,CARTON,12,BOTTLE,BOTTLE,100,120,1,000"));
        assertThat(response.body()).contains("validation.extraCells");
        assertThat(value(response.body(), "imported")).isEqualTo("0");
        assertThat(count(name)).isZero();
    }

    @Test
    void anOversizedFileIs413() throws Exception {
        assertThat(upload(PATH + "/import/check", new byte[2 * 1024 * 1024 + 1]).statusCode()).isEqualTo(413);
    }

    /** AHMS-116: what a prescription may name. No price is part of it. */
    @Test
    void prescribableMedicinesAreTheActiveOnesAndAnyMedicineCanBeLookedUp(@Autowired CatalogueService catalogue)
            throws Exception {
        String active = unique("Rx active");
        String inactive = unique("Rx inactive");
        assertThat(json("POST", PATH, item(active, "IT_OIL", "")).statusCode()).isEqualTo(201);
        assertThat(json("POST", PATH, item(inactive, "IT_OIL", "")).statusCode()).isEqualTo(201);
        long activeId = jdbc.queryForObject("SELECT id FROM pharmacy.item WHERE name_en = ?", Long.class, active);
        long inactiveId = jdbc.queryForObject("SELECT id FROM pharmacy.item WHERE name_en = ?", Long.class, inactive);
        jdbc.update("UPDATE pharmacy.item SET active = false WHERE id = ?", inactiveId);
        Long raw = jdbc.queryForObject("SELECT coalesce((SELECT id FROM pharmacy.item WHERE form_code IS NULL "
            + "LIMIT 1), -1)", Long.class);

        assertThat(catalogue.prescribable()).extracting(PrescribableItem::itemId)
            .contains(activeId).doesNotContain(inactiveId, raw);
        assertThat(catalogue.medicines(java.util.List.of(activeId, inactiveId, raw, -1L)))
            .containsOnlyKeys(activeId, inactiveId);
        PrescribableItem found = catalogue.medicines(java.util.List.of(activeId)).get(activeId);
        assertThat(found.nameEn()).isEqualTo(active);
        assertThat(found.unit()).isEqualTo("BOTTLE");
        assertThat(found.externalOnly()).isFalse();
    }
}
