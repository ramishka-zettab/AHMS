package com.zettab.ahms.treatment;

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
 * Session records made without a connection (AHMS-69): the body of the online call plus {@code sessionId}. Anything
 * unusable is refused as invalid input, never a server error, so it cannot block the computer's queue.
 */
abstract class SessionUploads<T> implements SyncChangeHandler {

    private final String changeType;
    private final Class<T> body;
    private final JsonMapper json;
    private final Validator validator;

    private SessionUploads(String changeType, Class<T> body, JsonMapper json, Validator validator) {
        this.changeType = changeType;
        this.body = body;
        this.json = json;
        this.validator = validator;
    }

    abstract void save(long sessionId, T request, ChangeContext context);

    @Override
    public String changeType() {
        return changeType;
    }

    @Override
    public String requiredPermission() {
        return "therapy.session.record";
    }

    @Override
    public String apply(ChangeContext context) {
        JsonNode id = context.payload() == null ? null : context.payload().get("sessionId");
        if (id == null || !id.isIntegralNumber() || !id.canConvertToLong()) {
            throw invalid("sessionId");
        }
        try {
            save(id.asLong(), read(context.payload()), context);
        } catch (SessionNotFoundException e) {
            throw new ChangeRejectedException("NOT_FOUND");
        } catch (SessionConflictException e) {
            throw new ChangeRejectedException("SESSION_CLOSED");
        }
        return String.valueOf(id.asLong());
    }

    private T read(JsonNode payload) {
        T request;
        try {
            request = json.treeToValue(payload, body);
        } catch (JacksonException | IllegalArgumentException e) {
            throw invalid("session");
        }
        List<FieldIssue> issues = validator.validate(request).stream().map(v -> FieldIssue.of(
            v.getPropertyPath().toString(), v.getConstraintDescriptor().getAnnotation().annotationType()
                .getSimpleName())).toList();
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        return request;
    }

    private static InvalidInputException invalid(String field) {
        return new InvalidInputException(List.of(FieldIssue.of(field, "invalid")));
    }

    @Component
    static class Start extends SessionUploads<StartSessionRequest> {

        private final SessionRecordService records;

        Start(SessionRecordService records, JsonMapper json, Validator validator) {
            super("treatment.session-start", StartSessionRequest.class, json, validator);
            this.records = records;
        }

        @Override
        void save(long sessionId, StartSessionRequest request, ChangeContext context) {
            records.startOffline(sessionId, request, context);
        }
    }

    @Component
    static class End extends SessionUploads<EndSessionRequest> {

        private final SessionRecordService records;

        End(SessionRecordService records, JsonMapper json, Validator validator) {
            super("treatment.session-end", EndSessionRequest.class, json, validator);
            this.records = records;
        }

        @Override
        void save(long sessionId, EndSessionRequest request, ChangeContext context) {
            records.endOffline(sessionId, request, context);
        }
    }
}
