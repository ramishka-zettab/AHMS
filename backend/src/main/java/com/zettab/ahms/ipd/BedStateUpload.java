package com.zettab.ahms.ipd;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.ChangeContext;
import com.zettab.ahms.sync.ChangeRejectedException;
import com.zettab.ahms.sync.SyncChangeHandler;
import jakarta.validation.Validator;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A bed's state changed on the ward's main computer (AHMS-79): the body of the online call plus {@code bedId}. Anything
 * unusable is refused as invalid input, never a server error, so it cannot block the computer's queue.
 */
@Component
class BedStateUpload implements SyncChangeHandler {

    private final BedBoardService board;
    private final JsonMapper json;
    private final Validator validator;

    BedStateUpload(BedBoardService board, JsonMapper json, Validator validator) {
        this.board = board;
        this.json = json;
        this.validator = validator;
    }

    @Override
    public String changeType() {
        return "ipd.bed-state";
    }

    @Override
    public String requiredPermission() {
        return BedBoardService.KEY;
    }

    @Override
    public String apply(ChangeContext context) {
        JsonNode id = context.payload() == null ? null : context.payload().get("bedId");
        if (id == null || !id.isIntegralNumber() || !id.canConvertToLong()) {
            throw invalid("bedId");
        }
        try {
            board.changeOffline(id.asLong(), read(context.payload()), context);
        } catch (IpdNotFoundException e) {
            throw new ChangeRejectedException("NOT_FOUND");
        } catch (BedBoardService.NotWardMainException e) {
            throw new ChangeRejectedException("NOT_WARD_MAIN");
        } catch (IpdConflictException e) {
            throw new ChangeRejectedException("BED_CHANGED");
        }
        return String.valueOf(id.asLong());
    }

    private BedStateRequest read(JsonNode payload) {
        BedStateRequest request;
        try {
            request = json.treeToValue(payload, BedStateRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw invalid("to");
        }
        if (!validator.validate(request).isEmpty()) {
            throw invalid("to");
        }
        return request;
    }

    private static InvalidInputException invalid(String field) {
        return new InvalidInputException(List.of(FieldIssue.of(field, "invalid")));
    }
}
