package com.zettab.ahms.patient;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.ChangeContext;
import com.zettab.ahms.sync.ChangeRejectedException;
import com.zettab.ahms.sync.ConflictDraft;
import com.zettab.ahms.sync.ConflictKind;
import com.zettab.ahms.sync.DeviceEdits;
import com.zettab.ahms.sync.SyncChangeHandler;
import com.zettab.ahms.sync.SyncConflictException;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Changes a patient from an offline upload (change type {@code patient.update}). The payload is
 * {@code {"pid": "...", "details": {...PatientUpdateRequest}}}; {@code details.version} is the version the computer
 * edited. If someone else changed the record meanwhile, nothing is written and both versions become a conflict.
 */
@Component
class PatientUpdateSyncHandler implements SyncChangeHandler {

    static final String CHANGE_TYPE = "patient.update";

    private final PatientRecordService service;
    private final DeviceEdits edits;
    private final JsonMapper json;

    PatientUpdateSyncHandler(PatientRecordService service, DeviceEdits edits, JsonMapper json) {
        this.service = service;
        this.edits = edits;
        this.json = json;
    }

    @Override
    public String changeType() {
        return CHANGE_TYPE;
    }

    @Override
    public String requiredPermission() {
        return "patient.create";
    }

    @Override
    public String apply(ChangeContext ctx) {
        // The same rule as the online edit: a limited patient.view grant sees no patient.
        PatientRecordController.requireAllPatients(ctx.principal());
        JsonNode pid = ctx.payload().get("pid");
        if (pid == null || !pid.isString() || pid.asString().indexOf('\u0000') >= 0) {
            throw invalid("pid");
        }
        PatientUpdateRequest request = details(ctx.payload().get("details"));
        long id = service.lockByPid(pid.asString()).orElseThrow(() -> new ChangeRejectedException("NOT_FOUND"));
        PatientDetails current = service.get(id);
        String entityId = String.valueOf(id);
        // Staleness first: what the record holds now must not decide whether an out-of-date edit is kept.
        boolean stale = request.version() != null && !edits.isBasedOn(ctx.deviceId(), ctx.principal().userId(),
            ctx.seq(), PatientConflictHandler.ENTITY, entityId, request.version(), current.version());
        List<FieldIssue> issues = stale ? service.checkStorable(request) : service.check(current, request);
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        if (stale) {
            throw new SyncConflictException(new ConflictDraft(ConflictKind.RECORD, PatientConflictHandler.ENTITY,
                entityId, request.version(), current.version(), PatientFields.of(request),
                PatientFields.of(current)));
        }
        PatientDetails after = service.update(id,
            new PatientUpdateRequest(current.version(), request.mobile(), request.email(), request.address(),
                request.cityCode(), request.patientType(), request.emergencyContact()),
            ctx.principal().userId(), ctx.ipAddress());
        edits.record(ctx.deviceId(), ctx.principal().userId(), ctx.seq(), PatientConflictHandler.ENTITY, entityId,
            current.version(), after.version());
        return current.pid();
    }

    private PatientUpdateRequest details(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw invalid("details");
        }
        try {
            return json.treeToValue(node, PatientUpdateRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw invalid("details");
        }
    }

    private static InvalidInputException invalid(String field) {
        return new InvalidInputException(List.of(FieldIssue.of(field, "invalid")));
    }
}
