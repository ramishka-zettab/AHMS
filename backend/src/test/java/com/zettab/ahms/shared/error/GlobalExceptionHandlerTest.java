package com.zettab.ahms.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final WebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/api/v1/x"));

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @SuppressWarnings("unused")
    void target(String name) { }

    @Test
    void unexpectedErrorsHideTheirDetails() throws Exception {
        MDC.put("traceId", "abc123");

        ResponseEntity<Object> response =
            handler.handleUnexpected(new IllegalStateException("patient Nimal 071-1234567"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        ApiError body = (ApiError) response.getBody();
        assertThat(body.code()).isEqualTo("INTERNAL_ERROR");
        assertThat(body.messageKey()).isEqualTo("error.internal");
        assertThat(body.fieldErrors()).isEmpty();
        assertThat(body.traceId()).isEqualTo("abc123");
        assertThat(body.toString()).doesNotContain("Nimal").doesNotContain("071");
    }

    @Test
    void unexpectedErrorsAreLoggedWithTheirStackButNotTheirMessage() throws Exception {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            handler.handleUnexpected(new IllegalStateException("patient Nimal 071-1234567"), request);
        } finally {
            logger.detachAppender(appender);
        }

        var event = appender.list.get(0);
        var proxy = event.getThrowableProxy();
        assertThat(proxy).isNotNull();
        assertThat(proxy.getMessage()).isEqualTo("java.lang.IllegalStateException");   // class name only
        assertThat(proxy.getStackTraceElementProxyArray()).isNotEmpty();
        assertThat(event.getFormattedMessage()).doesNotContain("Nimal");
        assertThat(proxy.getMessage()).doesNotContain("Nimal").doesNotContain("071");
    }

    @Test
    void crossFieldFailuresAreNotDropped() throws Exception {
        Method m = getClass().getDeclaredMethod("target", String.class);
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "body");
        result.addError(new org.springframework.validation.ObjectError(
            "body", new String[] {"EndAfterStart"}, null, "end must be after start"));

        ApiError body = (ApiError) handler.handleException(
            new MethodArgumentNotValidException(new MethodParameter(m, 0), result), request).getBody();

        assertThat(body.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.fieldErrors()).containsExactly(new FieldIssue("body", "validation.EndAfterStart"));
    }

    @Test
    void serverErrorsFromSpringAreLoggedUnderTheirTraceId() throws Exception {
        MDC.put("traceId", "t123");
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        ResponseEntity<Object> response;
        try {
            response = handler.handleException(
                new org.springframework.http.converter.HttpMessageNotWritableException("secret value"), request);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(((ApiError) response.getBody()).traceId()).isEqualTo("t123");
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getFormattedMessage()).contains("t123").doesNotContain("secret");
        assertThat(appender.list.get(0).getThrowableProxy().getMessage()).doesNotContain("secret");
    }

    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NOT_FOUND)
    static class ThingGoneException extends RuntimeException {
        ThingGoneException() {
            super("thing 42 of patient Nimal");
        }
    }

    @Test
    void exceptionsThatCarryTheirOwnStatusKeepIt() throws Exception {
        ResponseEntity<Object> response = handler.handleUnexpected(new ThingGoneException(), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ApiError body = (ApiError) response.getBody();
        assertThat(body.code()).isEqualTo("NOT_FOUND");
        assertThat(body.messageKey()).isEqualTo("error.http.404");
        assertThat(body.toString()).doesNotContain("Nimal");
    }

    @Test
    void validationFailuresListEachField() throws Exception {
        Method m = getClass().getDeclaredMethod("target", String.class);
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "body");
        result.addError(new FieldError("body", "name", null, false, new String[] {"NotBlank"}, null, "must not be blank"));
        result.addError(new FieldError("body", "age", -1, false, new String[] {"Min"}, null, "must be >= 0"));
        var ex = new MethodArgumentNotValidException(new MethodParameter(m, 0), result);

        ResponseEntity<Object> response = handler.handleException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiError body = (ApiError) response.getBody();
        assertThat(body.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.messageKey()).isEqualTo("error.validation");
        assertThat(body.fieldErrors()).containsExactlyInAnyOrder(
            new FieldIssue("name", "validation.NotBlank"),
            new FieldIssue("age", "validation.Min"));
        assertThat(body.traceId()).isNotBlank();
        assertThat(body.toString()).doesNotContain("-1");
    }

    @Test
    void invalidInputIsAClientErrorWithItsFields() throws Exception {
        ResponseEntity<Object> response = handler.handleInvalidInput(
            new InvalidInputException(List.of(new FieldIssue("page", "validation.Min"))), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiError body = (ApiError) response.getBody();
        assertThat(body.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.fieldErrors()).containsExactly(new FieldIssue("page", "validation.Min"));
    }

    @Test
    void aMissingConstraintCodeFallsBackToAGenericKey() throws Exception {
        Method m = getClass().getDeclaredMethod("target", String.class);
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "body");
        result.addError(new FieldError("body", "x", null, false, null, null, "bad"));

        ApiError body = (ApiError) handler.handleException(
            new MethodArgumentNotValidException(new MethodParameter(m, 0), result), request).getBody();

        assertThat(body.fieldErrors()).containsExactly(new FieldIssue("x", "validation.invalid"));
    }

    @SuppressWarnings("unused")
    void paged(@jakarta.validation.constraints.Min(1) int size) { }

    @Test
    void parameterValidationKeepsTheParameterName() throws Exception {
        Method m = getClass().getDeclaredMethod("paged", int.class);
        MethodParameter parameter = new MethodParameter(m, 0);
        parameter.initParameterNameDiscovery(new org.springframework.core.DefaultParameterNameDiscoverer());
        var error = new org.springframework.context.support.DefaultMessageSourceResolvable(
            new String[] {"Min.size", "Min.int", "Min"}, "must be >= 1");
        var validation = new org.springframework.validation.method.ParameterValidationResult(
            parameter, 0, List.of(error), null, null, null, (e, t) -> null);
        var ex = new org.springframework.web.method.annotation.HandlerMethodValidationException(
            org.springframework.validation.method.MethodValidationResult.create(this, m, List.of(validation)));

        ApiError body = (ApiError) handler.handleException(ex, request).getBody();

        assertThat(body.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.fieldErrors()).containsExactly(new FieldIssue("size", "validation.Min"));
    }

    @Test
    void standardWebErrorsUseTheSameShape() throws Exception {
        ResponseEntity<Object> response =
            handler.handleException(new NoResourceFoundException(HttpMethod.GET, "/nope", "nope"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ApiError body = (ApiError) response.getBody();
        assertThat(body.code()).isEqualTo("NOT_FOUND");
        assertThat(body.messageKey()).isEqualTo("error.http.404");
        assertThat(body.fieldErrors()).isEqualTo(List.of());
    }
}
