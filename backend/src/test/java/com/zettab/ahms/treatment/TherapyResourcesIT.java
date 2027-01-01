package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-65: the rooms and therapists that sessions are booked on. */
class TherapyResourcesIT extends PackageItSupport {

    private static final String ROOMS = "/api/v1/treatment/rooms";
    private static final String THERAPISTS = "/api/v1/treatment/therapists";
    private static final String USERS = "user.manage:F";

    private String roomType() throws Exception {
        String code = unique();
        assertThat(send("POST", "/api/v1/admin/reference-data/therapy_room_type/items", ADMIN,
            "{\"code\":\"" + code + "\",\"labels\":{\"en\":\"Test\"}}").statusCode()).isEqualTo(201);
        return code;
    }

    private static JsonNode read(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return JSON.readTree(response.body());
    }

    private long account() {
        return id("INSERT INTO core.app_user (username, display_name, status) VALUES (?, 'Test therapist', 'ACTIVE')",
            unique().toLowerCase());
    }

    @Test
    void aRoomIsAddedAndChanged() throws Exception {
        String name = unique();
        ObjectNode body = JSON.createObjectNode().put("name", " " + name + " ").put("roomType", roomType())
            .put("active", true);
        JsonNode room = read(send("POST", ROOMS, ADMIN, body.toString()), 201);
        assertThat(room.get("name").asString()).isEqualTo(name);
        long id = room.get("id").asLong();
        assertThat(send("POST", ROOMS, ADMIN, body.toString()).statusCode()).isEqualTo(409);

        body.put("active", false).put("version", room.get("version").asLong());
        assertThat(read(send("PUT", ROOMS + "/" + id, ADMIN, body.toString()), 200).get("active").asBoolean())
            .isFalse();
        assertThat(send("PUT", ROOMS + "/" + id, ADMIN, body.toString()).statusCode()).isEqualTo(409);
        assertThat(send("PUT", ROOMS + "/0", ADMIN, body.toString()).statusCode()).isEqualTo(404);
        refused(send("PUT", ROOMS + "/" + id, ADMIN, body.putNull("version").toString()), "version", "NotNull");
        refused(send("POST", ROOMS, ADMIN, body.put("roomType", "NOPE").toString()), "roomType", "UnknownCode");
        refused(send("POST", ROOMS, ADMIN, body.put("name", "\u2003").toString()), "name", "NotBlank");
        assertThat(audited("THERAPY_ROOM_CREATED", id)).isEqualTo(1);
        assertThat(audited("THERAPY_ROOM_CHANGED", id)).isEqualTo(1);
    }

    @Test
    void aTherapistIsAnAccountWithASex() throws Exception {
        long account = account();
        assertThat(read(send("GET", THERAPISTS + "/users", USERS, null), 200).findValuesAsString("id"))
            .contains(String.valueOf(account));
        ObjectNode body = JSON.createObjectNode().put("userId", account).put("genderCode", "FEMALE")
            .put("active", true);
        JsonNode therapist = read(send("POST", THERAPISTS, USERS, body.toString()), 201);
        assertThat(therapist.get("name").asString()).isEqualTo("Test therapist");
        long id = therapist.get("id").asLong();
        assertThat(send("POST", THERAPISTS, USERS, body.toString()).statusCode()).isEqualTo(409);
        assertThat(read(send("GET", THERAPISTS + "/users", USERS, null), 200).findValuesAsString("id"))
            .doesNotContain(String.valueOf(account));

        body.put("genderCode", "MALE").put("version", therapist.get("version").asLong());
        assertThat(read(send("PUT", THERAPISTS + "/" + id, USERS, body.toString()), 200).get("genderCode")
            .asString()).isEqualTo("MALE");
        assertThat(send("PUT", THERAPISTS + "/" + id, USERS, body.toString()).statusCode()).isEqualTo(409);
        refused(send("POST", THERAPISTS, USERS, body.put("genderCode", "NOPE").put("userId", account()).toString()),
            "genderCode", "UnknownCode");
        refused(send("POST", THERAPISTS, USERS, body.put("userId", 0).toString()), "userId", "Unknown");
        refused(send("POST", THERAPISTS, USERS, body.putNull("userId").toString()), "userId", "NotNull");
        assertThat(audited("THERAPIST_PROFILE_CREATED", id)).isEqualTo(1);
        assertThat(audited("THERAPIST_PROFILE_CHANGED", id)).isEqualTo(1);
    }

    @Test
    void onlyAFullGrantMaintainsThem() throws Exception {
        for (String[] call : new String[][] {{ROOMS, "settings.edit:L"}, {THERAPISTS, "user.manage:L"},
            {THERAPISTS + "/users", "user.manage:L"}}) {
            assertThat(send("GET", call[0], null, null).statusCode()).as(call[0]).isEqualTo(401);
            assertThat(send("GET", call[0], "patient.view:F", null).statusCode()).as(call[0]).isEqualTo(403);
            assertThat(send("GET", call[0], call[1], null).statusCode()).as(call[0]).isEqualTo(403);
        }
    }
}
