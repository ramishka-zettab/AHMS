package com.zettab.ahms.shared.error;

import com.zettab.ahms.security.AccessRefusals;
import com.zettab.ahms.shared.trace.TraceId;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.lang.Nullable;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into {@link ApiError}. Standard web errors (404, 405, 415 ...) come from the Spring base class;
 * anything unexpected becomes a 500 with no details. Logs keep the full stack trace and cause chain but only exception
 * class names, never messages, because messages can carry personal data.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    static final String INTERNAL_CODE = "INTERNAL_ERROR";
    static final String INTERNAL_KEY = "error.internal";
    static final String VALIDATION_CODE = "VALIDATION_FAILED";
    static final String VALIDATION_KEY = "error.validation";
    static final String HTTP_KEY_PREFIX = "error.http.";

    /** A copy of an exception for the log: same stack and cause chain, but only class names, never messages. */
    private static final class RedactedException extends RuntimeException {
        private static final int MAX_CAUSE_DEPTH = 10;

        RedactedException(Throwable original, int depth) {
            super(original.getClass().getName(),
                original.getCause() != null && depth < MAX_CAUSE_DEPTH
                    ? new RedactedException(original.getCause(), depth + 1) : null,
                false, true);
            setStackTrace(original.getStackTrace());
        }
    }

    /** Set by Spring; absent in plain unit tests, where refusals are then simply not audited. */
    private AccessRefusals refusals;

    @Autowired(required = false)
    void setRefusals(AccessRefusals refusals) {
        this.refusals = refusals;
    }

    /** A missing permission or a row outside the user's scope: 403 in the standard shape, and an audit row. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, WebRequest request) {
        if (refusals != null && request instanceof ServletWebRequest web) {
            HttpServletRequest http = web.getRequest();
            refusals.record(http, ex);
        }
        return handleExceptionInternal(ex, null, new HttpHeaders(), HttpStatus.FORBIDDEN, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        ResponseStatus declared = AnnotatedElementUtils.findMergedAnnotation(ex.getClass(), ResponseStatus.class);
        if (declared != null) {
            // The exception says which status it means; use the same error shape (never its message).
            return handleExceptionInternal(ex, null, new HttpHeaders(), declared.code(), request);
        }
        ApiError body = new ApiError(INTERNAL_CODE, INTERNAL_KEY, List.of(), TraceId.currentOrNew());
        LOG.error("Unexpected error traceId={}", body.traceId(), new RedactedException(ex, 0));
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        addIssues(issues, ex.getBindingResult().getFieldErrors(), ex.getBindingResult().getGlobalErrors());
        return validationFailed(issues, headers);
    }

    @ExceptionHandler(InvalidInputException.class)
    public ResponseEntity<Object> handleInvalidInput(InvalidInputException ex, WebRequest request) {
        return validationFailed(ex.issues(), new HttpHeaders());
    }

    /** Constraint annotations on controller parameters, for example {@code @RequestParam @Min(1) int size}. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            if (result instanceof ParameterErrors errors) {
                addIssues(issues, errors.getFieldErrors(), errors.getGlobalErrors());
            } else {
                String name = result.getMethodParameter().getParameterName();
                for (MessageSourceResolvable error : result.getResolvableErrors()) {
                    String[] codes = error.getCodes();
                    String code = codes == null || codes.length == 0 ? null : codes[codes.length - 1];
                    issues.add(FieldIssue.of(name != null ? name : "parameter", code));
                }
            }
        }
        return validationFailed(issues, headers);
    }

    /** Field errors name their field; class-level (cross-field) errors are named after the object they belong to. */
    private static void addIssues(List<FieldIssue> issues, List<FieldError> fieldErrors, List<ObjectError> globalErrors) {
        fieldErrors.forEach(e -> issues.add(FieldIssue.of(e.getField(), e.getCode())));
        globalErrors.forEach(e -> issues.add(FieldIssue.of(e.getObjectName(), e.getCode())));
    }

    private ResponseEntity<Object> validationFailed(List<FieldIssue> issues, HttpHeaders headers) {
        ApiError body = new ApiError(VALIDATION_CODE, VALIDATION_KEY, issues, TraceId.currentOrNew());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).headers(headers).body(body);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        HttpStatus known = HttpStatus.resolve(statusCode.value());
        String code = known != null ? known.name() : "HTTP_" + statusCode.value();
        ApiError error = new ApiError(code, HTTP_KEY_PREFIX + statusCode.value(), List.of(), TraceId.currentOrNew());
        if (statusCode.is5xxServerError()) {
            LOG.error("Server error {} traceId={}", statusCode.value(), error.traceId(), new RedactedException(ex, 0));
        }
        return ResponseEntity.status(statusCode).headers(headers).body(error);
    }
}
