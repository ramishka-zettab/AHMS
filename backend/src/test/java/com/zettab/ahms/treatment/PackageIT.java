package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-53: the packages the hospital sells, maintained by an admin and priced from the price list. */
class PackageIT extends PackageItSupport {

    private JsonNode listed(long id) throws Exception {
        for (JsonNode row : JSON.readTree(send("GET", PACKAGES, ADMIN, null).body())) {
            if (row.get("id").asLong() == id) {
                return row;
            }
        }
        throw new AssertionError("package " + id + " is not listed");
    }

    @Test
    void aPackageIsAddedAndListedWithTodaysPrice() throws Exception {
        ObjectNode body = packageBody(priceItem("PACKAGE", "42000.00"));
        long id = createPackage(body).get("id").asLong();

        JsonNode row = listed(id);
        assertThat(row.get("nameEn").asString()).isEqualTo(body.get("nameEn").asString());
        assertThat(row.get("nameSi").asString()).isEqualTo("පරීක්ෂණ");
        assertThat(row.get("nameTa").isNull()).isTrue();
        assertThat(row.get("days").asInt()).isEqualTo(7);
        assertThat(row.get("sessions").asInt()).isEqualTo(3);
        assertThat(row.get("price").decimalValue()).isEqualByComparingTo("42000.00");
        assertThat(row.get("active").asBoolean()).isTrue();
        assertThat(audited("PACKAGE_CREATED", id)).isEqualTo(1);
    }

    @Test
    void aPackageIsChangedAndMadeInactive() throws Exception {
        long item = priceItem("PACKAGE", "100.00");
        JsonNode created = createPackage(packageBody(item));
        long id = created.get("id").asLong();
        ObjectNode change = packageBody(item).put("sessions", 5).put("active", false)
            .put("lockVersion", created.get("lockVersion").asLong());

        HttpResponse<String> changed = send("PUT", PACKAGES + "/" + id, ADMIN, change.toString());
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        assertThat(listed(id).get("sessions").asInt()).isEqualTo(5);
        assertThat(listed(id).get("active").asBoolean()).isFalse();
        assertThat(audited("PACKAGE_CHANGED", id)).isEqualTo(1);

        assertThat(send("PUT", PACKAGES + "/" + id, ADMIN, change.toString()).statusCode()).isEqualTo(409);
        change.remove("lockVersion");
        refused(send("PUT", PACKAGES + "/" + id, ADMIN, change.toString()), "lockVersion", "NotNull");
        assertThat(send("PUT", PACKAGES + "/0", ADMIN, change.put("lockVersion", 0).toString()).statusCode())
            .isEqualTo(404);
    }

    @Test
    void aNameIsUsedOnce() throws Exception {
        long item = priceItem("PACKAGE", "100.00");
        ObjectNode body = packageBody(item);
        createPackage(body);
        body.put("nameEn", " " + body.get("nameEn").asString().toLowerCase() + " ");
        assertThat(send("POST", PACKAGES, ADMIN, body.toString()).statusCode()).isEqualTo(409);

        JsonNode other = createPackage(packageBody(item));
        body.put("lockVersion", other.get("lockVersion").asLong());
        assertThat(send("PUT", PACKAGES + "/" + other.get("id").asLong(), ADMIN, body.toString()).statusCode())
            .isEqualTo(409);
    }

    @ParameterizedTest
    @CsvSource({"days,0", "days,366", "sessions,0", "sessions,1000"})
    void aNumberOutsideItsRangeIsRefused(String field, int value) throws Exception {
        refused(send("POST", PACKAGES, ADMIN, packageBody(priceItem("PACKAGE", "100.00")).put(field, value)
            .toString()), field, "Range");
    }

    @Test
    void onlyAPackagePriceIsAccepted() throws Exception {
        refused(send("POST", PACKAGES, ADMIN, packageBody(0).toString()), "priceItemId", "Unknown");
        refused(send("POST", PACKAGES, ADMIN, packageBody(priceItem("THERAPY", "100.00")).toString()),
            "priceItemId", "Unknown");
    }

    @Test
    void onlyAFullSettingsGrantOpensThePackages() throws Exception {
        String body = packageBody(priceItem("PACKAGE", "100.00")).toString();
        for (String[] call : new String[][] {
            {"GET", PACKAGES, null}, {"POST", PACKAGES, body}, {"PUT", PACKAGES + "/1", body}}) {
            assertThat(send(call[0], call[1], null, call[2]).statusCode()).as(call[0]).isEqualTo(401);
            assertThat(send(call[0], call[1], "package.sell:F", call[2]).statusCode()).as(call[0]).isEqualTo(403);
            assertThat(send(call[0], call[1], "settings.edit:L", call[2]).statusCode()).as(call[0]).isEqualTo(403);
        }
    }
}
