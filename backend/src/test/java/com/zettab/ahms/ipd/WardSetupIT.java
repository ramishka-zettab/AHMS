package com.zettab.ahms.ipd;

import static com.zettab.ahms.ipd.IpdTestData.code;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-74: the admin sets up wards, rooms and beds. */
class WardSetupIT extends BedItSupport {

    private static final String ADMIN = "settings.edit:F";
    private static final String IPD = "/api/v1/ipd/";

    private static ObjectNode ward(String kind, String sex) {
        return JSON.createObjectNode().put("code", code()).put("name", "Ward " + code()).put("wardType", kind)
            .put("sexCode", sex).put("active", true);
    }

    private static ObjectNode room(String number) {
        return JSON.createObjectNode().put("roomNo", number).put("airConditioned", true).put("active", true);
    }

    private static ObjectNode bed(String number) {
        return JSON.createObjectNode().put("bedNo", number).put("active", true);
    }

    private long create(String path, ObjectNode body) throws Exception {
        HttpResponse<String> created = send("POST", IPD + path, ADMIN, body);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private JsonNode read(long ward) throws Exception {
        for (JsonNode found : JSON.readTree(send("GET", IPD + "wards", ADMIN, null).body())) {
            if (found.get("id").asLong() == ward) {
                return found;
            }
        }
        throw new AssertionError("ward not listed");
    }

    @Test
    void everyCallNeedsTheFullKey() throws Exception {
        String[][] calls = {{"GET", "wards", null}, {"POST", "wards", ward("PAYING", null).toString()},
            {"PUT", "wards/1", ward("PAYING", null).toString()}, {"POST", "wards/1/rooms", room("1").toString()},
            {"PUT", "rooms/1", room("1").toString()}, {"POST", "rooms/1/beds", bed("1").toString()},
            {"PUT", "beds/1", bed("1").toString()},
            {"POST", "beds/1/state", stateBody(1, "FREE", "BLOCKED", "Test").toString()}};
        for (String[] call : calls) {
            assertThat(send(call[0], IPD + call[1], null, call[2]).statusCode()).as(call[1]).isEqualTo(401);
            assertThat(send(call[0], IPD + call[1], "bed.allocate:F", call[2]).statusCode()).as(call[1])
                .isEqualTo(403);
            assertThat(send(call[0], IPD + call[1], "settings.edit:L", call[2]).statusCode()).as(call[1])
                .isEqualTo(403);
        }
    }

    @Test
    void aPayingRoomComesWithItsOneBedAndTakesNoOther() throws Exception {
        long ward = create("wards", ward("PAYING", null));
        long room = create("wards/" + ward + "/rooms", room("101"));
        JsonNode listed = read(ward).get("rooms").get(0);
        assertThat(listed.get("roomNo").asString()).isEqualTo("101");
        assertThat(listed.get("airConditioned").asBoolean()).isTrue();
        assertThat(listed.get("beds")).hasSize(1);
        assertThat(listed.get("beds").get(0).get("state").asString()).isEqualTo("FREE");
        assertThat(listed.toString()).doesNotContainIgnoringCase("rate").doesNotContainIgnoringCase("price");
        assertThat(refusals(send("POST", IPD + "rooms/" + room + "/beds", ADMIN, bed("2"))))
            .containsExactly("bedNo OneBed");
        assertThat(audited("WARD_CREATED", "ward", ward)).isEqualTo(1);
        assertThat(audited("ROOM_CREATED", "room", room)).isEqualTo(1);
    }

    @Test
    void aNonPayingWardSaysForWhichSexAndHasSharedRooms() throws Exception {
        assertThat(refusals(send("POST", IPD + "wards", ADMIN, ward("NON_PAYING", null))))
            .containsExactly("sexCode NotNull");
        assertThat(refusals(send("POST", IPD + "wards", ADMIN, ward("NON_PAYING", "NOBODY"))))
            .containsExactly("sexCode UnknownCode");
        long ward = create("wards", ward("NON_PAYING", "FEMALE"));
        long room = create("wards/" + ward + "/rooms", room("Hall"));
        create("rooms/" + room + "/beds", bed("K-01"));
        create("rooms/" + room + "/beds", bed("K-02"));
        assertThat(read(ward).get("rooms").get(0).get("beds")).hasSize(2);
    }

    @Test
    void aNameInUseIsNamed() throws Exception {
        ObjectNode first = ward("NON_PAYING", "MALE");
        long ward = create("wards", first);
        assertThat(refusals(send("POST", IPD + "wards", ADMIN,
            ward("PAYING", null).put("name", first.get("name").asString().toUpperCase())))).containsExactly("name NameTaken");
        assertThat(refusals(send("POST", IPD + "wards", ADMIN,
            ward("PAYING", null).put("code", first.get("code").asString())))).containsExactly("code NameTaken");
        long room = create("wards/" + ward + "/rooms", room("a1"));
        assertThat(refusals(send("POST", IPD + "wards/" + ward + "/rooms", ADMIN, room("A1"))))
            .containsExactly("roomNo NameTaken");
        create("rooms/" + room + "/beds", bed("k1"));
        assertThat(refusals(send("POST", IPD + "rooms/" + room + "/beds", ADMIN, bed(" K1 "))))
            .containsExactly("bedNo NameTaken");
    }

    @Test
    void aChangeNeedsTheVersionReadAndKeepsCodeAndKind() throws Exception {
        ObjectNode body = ward("PAYING", null);
        long ward = create("wards", body);
        assertThat(send("PUT", IPD + "wards/" + ward, ADMIN, body.deepCopy().put("name", "Ward " + code())
            .put("version", 0)).statusCode()).isEqualTo(204);
        assertThat(send("PUT", IPD + "wards/" + ward, ADMIN, body.deepCopy().put("version", 0)).statusCode())
            .isEqualTo(409);
        assertThat(refusals(send("PUT", IPD + "wards/" + ward, ADMIN, body))).containsExactly("version NotNull");
        assertThat(refusals(send("PUT", IPD + "wards/" + ward, ADMIN, body.deepCopy().put("code", code())
            .put("version", 1)))).containsExactly("code Immutable");
        assertThat(refusals(send("PUT", IPD + "wards/" + ward, ADMIN, body.deepCopy().put("wardType", "NON_PAYING")
            .put("sexCode", "MALE").put("version", 1)))).containsExactly("wardType Immutable");

        long room = create("wards/" + ward + "/rooms", room("7"));
        assertThat(send("PUT", IPD + "rooms/" + room, ADMIN, room("8").put("airConditioned", false).put("version", 0))
            .statusCode()).isEqualTo(204);
        assertThat(read(ward).get("rooms").get(0).get("roomNo").asString()).isEqualTo("8");
        assertThat(read(ward).get("rooms").get(0).get("airConditioned").asBoolean()).isFalse();
        for (String path : new String[] {"wards/0", "rooms/0", "beds/0"}) {
            ObjectNode any = path.startsWith("w") ? body : path.startsWith("r") ? room("1") : bed("1");
            assertThat(send("PUT", IPD + path, ADMIN, any.deepCopy().put("version", 0)).statusCode()).as(path)
                .isEqualTo(404);
        }
    }

    @Test
    void whatHoldsAPatientStaysInUse() throws Exception {
        long ward = create("wards", ward("PAYING", null));
        long room = create("wards/" + ward + "/rooms", room("1"));
        long bed = read(ward).get("rooms").get(0).get("beds").get(0).get("id").asLong();
        IpdTestData.allocate(jdbc, IpdTestData.admission(jdbc, IpdTestData.patient(jdbc), IpdTestData.doctor(jdbc),
            "PAYING"), bed);
        assertThat(refusals(send("PUT", IPD + "rooms/" + room, ADMIN, room("1").put("active", false)
            .put("version", 0)))).containsExactly("active Occupied");
        assertThat(send("POST", IPD + "beds/" + bed + "/state", ADMIN, stateBody(bed, "FREE", "BLOCKED", "Broken"))
            .statusCode()).isEqualTo(409);
    }

    @Test
    void aBedIsBlockedAndUnblockedWithAReason() throws Exception {
        long ward = create("wards", ward("PAYING", null));
        create("wards/" + ward + "/rooms", room("1"));
        long bed = read(ward).get("rooms").get(0).get("beds").get(0).get("id").asLong();
        String path = IPD + "beds/" + bed + "/state";
        assertThat(refusals(send("POST", path, ADMIN, stateBody(bed, "FREE", "BLOCKED", "  "))))
            .containsExactly("reason NotBlank");
        assertThat(send("POST", path, ADMIN, stateBody(bed, "FREE", "BLOCKED", " Broken frame ")).statusCode())
            .isEqualTo(204);
        JsonNode blocked = read(ward).get("rooms").get(0).get("beds").get(0);
        assertThat(blocked.get("state").asString()).isEqualTo("BLOCKED");
        assertThat(blocked.get("mark").asString()).isEqualTo(mark(bed));
        assertThat(blocked.get("reason").asString()).isEqualTo("Broken frame");
        assertThat(refusals(send("POST", path, ADMIN, stateBody(bed, "BLOCKED", "FREE", null))))
            .containsExactly("reason NotBlank");
        assertThat(send("POST", path, ADMIN, stateBody(bed, "BLOCKED", "FREE", "Repaired")).statusCode()).isEqualTo(204);
        assertThat(read(ward).get("rooms").get(0).get("beds").get(0).get("reason").isNull()).isTrue();
        // Reserving is daily work on the board, not setup.
        assertThat(refusals(send("POST", path, ADMIN, stateBody(bed, "FREE", "RESERVED", "Test"))))
            .containsExactly("to invalid");
        assertThat(audited("BED_STATE_CHANGED", "bed", bed)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE entity_id = ? "
            + "AND details::text LIKE '%Broken%'", Integer.class, String.valueOf(bed))).isZero();
    }
}
