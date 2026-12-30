package com.zettab.ahms.patient;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.ChangeContext;
import com.zettab.ahms.sync.SyncChangeHandler;
import com.zettab.ahms.sync.TempNumbers;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Registers a patient from an offline upload (change type {@code patient.register}). The payload is
 * {@code {"tempNumber": "TMP-...", "quick": false, "registration": {...}}}. The server issues the PID, records the
 * temporary number to PID mapping and returns the PID, so the device can swap its local copy. A malformed payload is
 * refused as invalid input, never a server error, so it cannot block the device's queue.
 */
@Component
class PatientRegisterSyncHandler implements SyncChangeHandler {

    static final String CHANGE_TYPE = "patient.register";
    private static final String PERMISSION = "patient.create";
    /** Same bound as {@code sync.temp_number_map.temp_number}. */
    private static final int TEMP_NUMBER_MAX = 60;

    private final PatientRegistrationService service;
    private final TempNumbers tempNumbers;
    private final JsonMapper json;

    PatientRegisterSyncHandler(PatientRegistrationService service, TempNumbers tempNumbers, JsonMapper json) {
        this.service = service;
        this.tempNumbers = tempNumbers;
        this.json = json;
    }

    @Override
    public String changeType() {
        return CHANGE_TYPE;
    }

    @Override
    public String requiredPermission() {
        return PERMISSION;
    }

    @Override
    public boolean remapsTempNumbers() {
        return false;
    }

    @Override
    public String ownTempNumber(JsonNode payload) {
        JsonNode temp = payload == null ? null : payload.get("tempNumber");
        return temp == null || !temp.isString() || temp.asString().isBlank()
                || temp.asString().length() > TEMP_NUMBER_MAX || temp.asString().indexOf('\u0000') >= 0
            ? null : temp.asString();
    }

    @Override
    public String apply(ChangeContext ctx) {
        JsonNode payload = ctx.payload();
        String temp = ownTempNumber(payload);
        if (temp == null) {
            throw new InvalidInputException(List.of(FieldIssue.of("tempNumber", "invalid")));
        }
        JsonNode quickNode = payload.get("quick");
        if (quickNode != null && !quickNode.isNull() && !quickNode.isBoolean()) {
            throw new InvalidInputException(List.of(FieldIssue.of("quick", "invalid")));
        }
        boolean quick = quickNode != null && quickNode.asBoolean(false);
        JsonNode registration = payload.get("registration");
        if (registration == null || !registration.isObject()) {
            throw invalidRegistration();
        }

        RegisterPatientRequest full = null;
        QuickRegisterPatientRequest quickRequest = null;
        try {
            if (quick) {
                quickRequest = json.treeToValue(registration, QuickRegisterPatientRequest.class);
            } else {
                full = json.treeToValue(registration, RegisterPatientRequest.class);
            }
        } catch (JacksonException | IllegalArgumentException e) {
            throw invalidRegistration();
        }

        String userId = ctx.principal().userId();
        PatientRegistrationView view = service.registerOffline(full, quickRequest, userId, ctx.deviceId(),
            ctx.ipAddress(), ctx.eventAt());
        if (temp.equals(view.pid())) {
            // sync.temp_number_map refuses temp = permanent; refuse it here, so it is not a server error.
            throw new InvalidInputException(List.of(FieldIssue.of("tempNumber", "invalid")));
        }
        tempNumbers.map(ctx.deviceId(), PatientRegistrationService.PATIENT_DOC_TYPE, temp, view.pid(),
            userId, ctx.ipAddress());
        return view.pid();
    }

    private static InvalidInputException invalidRegistration() {
        return new InvalidInputException(List.of(FieldIssue.of("registration", "invalid")));
    }
}
