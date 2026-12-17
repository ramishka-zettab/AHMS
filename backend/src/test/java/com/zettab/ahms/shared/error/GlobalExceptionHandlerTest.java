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
