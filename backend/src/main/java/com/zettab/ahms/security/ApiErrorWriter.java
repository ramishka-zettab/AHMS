package com.zettab.ahms.security;

import com.zettab.ahms.shared.error.ApiError;
import com.zettab.ahms.shared.trace.TraceId;
import com.zettab.ahms.shared.trace.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Writes an {@link ApiError} from the security chain, where the MVC exception handler is not reached. */
@Component
public class ApiErrorWriter {

    private final JsonMapper json;

    ApiErrorWriter(JsonMapper json) {
        this.json = json;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String code,
            String messageKey) throws IOException {
        String header = response.getHeader(TraceIdFilter.HEADER);
        String traceId = header != null ? header : TraceId.currentOrNew();
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json.writeValueAsString(new ApiError(code, messageKey, List.of(), traceId)));
    }
}
