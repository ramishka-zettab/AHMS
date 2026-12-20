# Worked example: room cleaning log

An illustrative module (`housekeeping`, table `ipd.room_cleaning`) that shows every item of the [endpoint checklist](SKILL.md#endpoint-checklist). It is not part of AHMS; do not copy the names, copy the shape. It uses the existing key `nursing.note` so it passes `PermissionKeysExistIT`.

**Verified (AHMS-55):** every Java block below was placed in `backend/src`, `./mvnw test-compile` succeeded and `EndpointGuardArchTest` passed with the controller present (3 tests, 0 failures); the files were then removed. The integration test and the SQL were **not** run: no Docker or PostgreSQL was available when this was written. Run them with the real migration number before relying on them.

## 1. Migration (`V0NN__ipd_room_cleaning.sql`)

Use the next free number (see `ahms-db-migration`), not `0NN`.

```sql
-- Room cleaning log (AHMS-NNN): one row per cleaning, so a ward can show when a room was last cleaned.
-- Rows are never changed or deleted: a wrong entry is corrected by a new row.

CREATE TABLE ipd.room_cleaning (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ward_code   varchar(20)  NOT NULL,   -- plain code until the ward table exists
    note        varchar(200) NOT NULL,
    recorded_by varchar(100) NOT NULL,
    recorded_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT room_cleaning_ward_not_blank CHECK (btrim(ward_code) <> ''),
    CONSTRAINT room_cleaning_note_not_blank CHECK (btrim(note) <> '')
);

CREATE INDEX room_cleaning_ward_code_idx ON ipd.room_cleaning (ward_code);

-- Never changed, never deleted: a correction is a new row (as core.number_sequence_protect does).
CREATE FUNCTION ipd.room_cleaning_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'room_cleaning rows cannot be changed or deleted' USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER room_cleaning_protect BEFORE UPDATE OR DELETE ON ipd.room_cleaning
    FOR EACH ROW EXECUTE FUNCTION ipd.room_cleaning_protect();
```

## 2. Java

### `CleaningRequest.java`

```java
package com.zettab.ahms.housekeeping;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of "record a cleaning". Bean Validation rejects bad input before the service runs (400 VALIDATION_FAILED). */
public record CleaningRequest(@NotBlank @Size(max = 20) String wardCode, @NotBlank @Size(max = 200) String note) {
}
```

### `CleaningView.java`

```java
package com.zettab.ahms.housekeeping;

import java.time.Instant;

/** What the API returns. A DTO, never a table row or an entity: the wire shape changes only on purpose. */
public record CleaningView(long id, String wardCode, String note, String recordedBy, Instant recordedAt) {
}
```

### `CleaningNotFoundException.java`

```java
package com.zettab.ahms.housekeeping;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No cleaning has this id, or it is in a ward the caller may not see. Becomes a 404 in the standard error shape. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class CleaningNotFoundException extends RuntimeException {

    public CleaningNotFoundException() {
        super("Cleaning not found");
    }
}
```

### `CleaningService.java`

```java
package com.zettab.ahms.housekeeping;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Records and lists room cleanings. Every read and write is limited to the caller's wards. */
@Service
public class CleaningService {

    static final String ENTITY = "room_cleaning";

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    CleaningService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** The audit row is written in the same transaction, so it commits or rolls back with the cleaning. */
    @Transactional
    public CleaningView record(CleaningRequest request, DataScope scope, String userId, String ip) {
        scope.requireWard(request.wardCode());   // 403 OUTSIDE_SCOPE, checked on the server
        CleaningView view = jdbc.queryForObject(
            "INSERT INTO ipd.room_cleaning (ward_code, note, recorded_by) VALUES (?, ?, ?) "
                + "RETURNING id, ward_code, note, recorded_by, recorded_at",
            (rs, row) -> map(rs), request.wardCode(), request.note(), userId);
        // Ids and codes only. The free-text note can hold personal data and stays out of the audit log.
        audit.record(new AuditEvent(userId, null, ip, "ROOM_CLEANING_RECORDED", ENTITY, String.valueOf(view.id()),
            null, null, Map.of("wardCode", view.wardCode())));
        return view;
    }

    @Transactional(readOnly = true)
    public CleaningView get(long id, DataScope scope) {
        List<CleaningView> found = jdbc.query(
            "SELECT id, ward_code, note, recorded_by, recorded_at FROM ipd.room_cleaning WHERE id = ?",
            (rs, row) -> map(rs), id);
        // A row in another ward looks the same as a missing row: the caller learns nothing about it.
        if (found.isEmpty() || !scope.wardIds().contains(found.get(0).wardCode())) {
            throw new CleaningNotFoundException();
        }
        return found.get(0);
    }

    /** The ward filter is part of the query, so the totals and every page count only the caller's rows. */
    @Transactional(readOnly = true)
    public PageResult<CleaningView> list(DataScope scope, PageQuery page) {
        List<String> wards = new ArrayList<>(scope.wardIds());
        if (wards.isEmpty()) {
            return PageResult.of(List.of(), page, 0);   // no ward means no rows, never all rows
        }
        String marks = String.join(", ", wards.stream().map(w -> "?").toList());
        Long total = jdbc.queryForObject(
            "SELECT count(*) FROM ipd.room_cleaning WHERE ward_code IN (" + marks + ")", Long.class, wards.toArray());
        List<Object> params = new ArrayList<>(wards);
        params.add(page.size());
        params.add((long) page.page() * page.size());
        List<CleaningView> items = jdbc.query(
            "SELECT id, ward_code, note, recorded_by, recorded_at FROM ipd.room_cleaning "
                + "WHERE ward_code IN (" + marks + ") ORDER BY id DESC LIMIT ? OFFSET ?",
            (rs, row) -> map(rs), params.toArray());
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    private static CleaningView map(ResultSet rs) throws SQLException {
        return new CleaningView(rs.getLong("id"), rs.getString("ward_code"), rs.getString("note"),
            rs.getString("recorded_by"), rs.getObject("recorded_at", java.time.OffsetDateTime.class).toInstant());
    }
}
```

### `CleaningController.java`

```java
package com.zettab.ahms.housekeeping;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Room cleaning log. Needs {@code nursing.note}; the rows are limited to the caller's wards. */
@RestController
@RequestMapping("/api/v1/room-cleanings")
@PreAuthorize("hasPermission(null, 'nursing.note')")
public class CleaningController {

    private final CleaningService service;

    CleaningController(CleaningService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CleaningView record(@Valid @RequestBody CleaningRequest body, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.record(body, DataScope.of(principal), principal.userId(), request.getRemoteAddr());
    }

    @GetMapping("/{id}")
    public CleaningView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.get(id, DataScope.of(principal));
    }

    @GetMapping
    public PageResult<CleaningView> list(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.list(DataScope.of(principal), PageQuery.of(page, size));
    }
}
```

## 3. Integration test

`CleaningControllerIT.java`: not signed in is 401, a missing key is 403, a ward outside the scope is 403, bad input is 400 in the standard shape, a nurse in the ward gets 201, the audit row holds the ward but not the note, another ward's row is 404 and absent from the list, and the table refuses an update.

```java
package com.zettab.ahms.housekeeping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** The three negative tests every endpoint needs, plus the happy path. Synthetic data only. */
class CleaningControllerIT extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private HttpResponse<String> post(String user, String grants, String wards, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/room-cleanings"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
        if (user != null) {
            request.header("X-Test-User", user);
        }
        if (grants != null) {
            request.header("X-Test-Grants", grants);
        }
        if (wards != null) {
            request.header("X-Test-Wards", wards);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String user, String grants, String wards) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("X-Test-User", user).header("X-Test-Grants", grants).header("X-Test-Wards", wards);
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String newUser() {
        return "test-" + UUID.randomUUID();
    }

    private static final String BODY = "{\"wardCode\":\"W1\",\"note\":\"mopped\"}";

    @Test
    void notSignedInIs401() throws Exception {
        assertThat(post(null, null, null, BODY).statusCode()).isEqualTo(401);
    }

    @Test
    void missingPermissionIs403() throws Exception {
        HttpResponse<String> response = post(newUser(), "patient.view:F", "W1", BODY);
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("\"code\":\"FORBIDDEN\"");
    }

    @Test
    void wardOutsideTheScopeIs403() throws Exception {
        assertThat(post(newUser(), "nursing.note:F", "W2", BODY).statusCode()).isEqualTo(403);
    }

    @Test
    void badInputIs400WithTheStandardShape() throws Exception {
        HttpResponse<String> response = post(newUser(), "nursing.note:F", "W1", "{\"wardCode\":\"W1\",\"note\":\"\"}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("VALIDATION_FAILED").contains("validation.NotBlank");
    }

    @Test
    void aNurseInTheWardRecordsACleaning() throws Exception {
        assertThat(post(newUser(), "nursing.note:F", "W1", BODY).statusCode()).isEqualTo(201);
    }

    @Test
    void theCleaningIsAuditedWithoutTheNote() throws Exception {
        String user = newUser();
        post(user, "nursing.note:F", "W1", BODY);
        List<String> details = jdbc.queryForList("SELECT details::text FROM audit.audit_event "
            + "WHERE action = 'ROOM_CLEANING_RECORDED' AND user_id = ?", String.class, user);
        assertThat(details).hasSize(1);
        assertThat(details.get(0)).contains("W1").doesNotContain("mopped");
    }

    @Test
    void aRowInAnotherWardIs404AndTheListShowsOnlyTheCallersWards() throws Exception {
        HttpResponse<String> created = post(newUser(), "nursing.note:F", "W1", BODY);
        Matcher id = Pattern.compile("\"id\":(\\d+)").matcher(created.body());
        assertThat(id.find()).isTrue();

        assertThat(get("/api/v1/room-cleanings/" + id.group(1), newUser(), "nursing.note:F", "W2").statusCode())
            .isEqualTo(404);
        assertThat(get("/api/v1/room-cleanings", newUser(), "nursing.note:F", "W2").body()).doesNotContain("mopped");
    }

    @Test
    void aCleaningRowCannotBeChanged() throws Exception {
        post(newUser(), "nursing.note:F", "W1", BODY);
        assertThatThrownBy(() -> jdbc.update("UPDATE ipd.room_cleaning SET note = 'x'"))
            .hasMessageContaining("cannot be changed or deleted");
    }
}
```
