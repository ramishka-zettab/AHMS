package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.ChangeContext;
import com.zettab.ahms.sync.SyncChangeHandler;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Records a walk-in uploaded from an offline computer (change type {@code opd.walk-in}). The payload is
 * {@code {"pid", "doctorId", "tokenNo", "visitType"?, "reason"?, "complaint"?}}; a temporary patient number in
 * {@code pid} has already been swapped for the permanent one. A malformed payload is refused as invalid input, never
 * a server error, so it cannot block the computer's queue.
 */
@Component
class WalkInSyncHandler implements SyncChangeHandler {

    static final String CHANGE_TYPE = "opd.walk-in";
    private static final String PERMISSION = "appointment.manage";
    /** Same bound as {@link WalkInRequest}. */
    private static final int TEXT_MAX = 500;

    private final WalkInService service;

    WalkInSyncHandler(WalkInService service) {
        this.service = service;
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
    public String apply(ChangeContext ctx) {
        JsonNode payload = ctx.payload();
        JsonNode doctor = payload.get("doctorId");
        if (doctor == null || !doctor.canConvertToLong()) {
            throw invalid("doctorId");
        }
        return String.valueOf(service.recordOffline(text(payload, "pid"), doctor.asLong(), visitType(payload),
            text(payload, "reason"), text(payload, "complaint"), text(payload, "tokenNo"), ctx.deviceId(),
            ctx.eventAt(), ctx.principal().userId()));
    }

    /** The text of a field, null when absent; anything unusable is refused. */
    private static String text(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString() || node.asString().length() > TEXT_MAX || node.asString().indexOf('\u0000') >= 0) {
            throw invalid(field);
        }
        return node.asString();
    }

    private static PayerType visitType(JsonNode payload) {
        String name = text(payload, "visitType");
        if (name == null) {
            return null;
        }
        for (PayerType type : PayerType.values()) {
            if (type.name().equals(name)) {
                return type;
            }
        }
        throw invalid("visitType");
    }

    private static InvalidInputException invalid(String field) {
        return new InvalidInputException(List.of(FieldIssue.of(field, "invalid")));
    }
}
