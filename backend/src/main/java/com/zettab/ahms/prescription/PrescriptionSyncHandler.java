package com.zettab.ahms.prescription;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.ChangeContext;
import com.zettab.ahms.sync.SyncChangeHandler;
import jakarta.validation.Validator;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saves a prescription typed on an offline computer (change type {@code pharmacy.prescription}). The payload is a
 * {@link PrescriptionRequest} plus {@code tempNumber} ({@code RX-<device>-0001}) and {@code pid}; {@code visitId}
 * is null when the computer did not know it. The server returns the RX number and maps the temporary one to it. A
 * malformed payload is refused as invalid input, never a server error, so it cannot block the computer's queue.
 */
@Component
class PrescriptionSyncHandler implements SyncChangeHandler {

    static final String CHANGE_TYPE = "pharmacy.prescription";
    /** As wide as {@code patient.patient.pid} and a temporary number need. */
    private static final int TEXT_MAX = 60;

    private final PrescriptionService service;
    private final JsonMapper json;
    private final Validator validator;

    PrescriptionSyncHandler(PrescriptionService service, JsonMapper json, Validator validator) {
        this.service = service;
        this.json = json;
        this.validator = validator;
    }

    @Override
    public String changeType() {
        return CHANGE_TYPE;
    }

    @Override
    public String requiredPermission() {
        return PrescriptionController.ENTER;
    }

    /**
     * The handler maps its own temporary number, so it must see that number as typed, or a reused one could not be
     * refused. A temporary patient number in {@code pid} is followed by the service.
     */
    @Override
    public boolean remapsTempNumbers() {
        return false;
    }

    @Override
    public String apply(ChangeContext ctx) {
        JsonNode payload = ctx.payload();
        String temp = text(payload, "tempNumber");
        if (!temp.matches("RX-" + Pattern.quote(ctx.deviceId()) + "-[0-9]{4,}")) {
            throw invalid("tempNumber");
        }
        return service.enterOffline(request(payload), text(payload, "pid"), temp, ctx).rxNo();
    }

    private PrescriptionRequest request(JsonNode payload) {
        PrescriptionRequest request;
        try {
            request = json.treeToValue(payload, PrescriptionRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw invalid("prescription");
        }
        List<FieldIssue> issues = validator.validate(request).stream()
            .map(v -> FieldIssue.of(v.getPropertyPath().toString(),
                v.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName()))
            .toList();
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        return request;
    }

    private static String text(JsonNode payload, String field) {
        JsonNode node = payload == null ? null : payload.get(field);
        if (node == null || !node.isString() || node.asString().isBlank() || node.asString().length() > TEXT_MAX
                || node.asString().indexOf('\u0000') >= 0) {
            throw invalid(field);
        }
        return node.asString();
    }

    private static InvalidInputException invalid(String field) {
        return new InvalidInputException(List.of(FieldIssue.of(field, "invalid")));
    }
}
