package io.github.snipeit.jira.rest;

import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.client.SnipeItException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/** Errors reach the browser as {@code {"error": "..."}}. */
@Provider
public class ApiExceptionMapper implements ExceptionMapper<ApiException> {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionMapper.class);

    @Override
    public Response toResponse(ApiException exception) {
        String message = exception.getMessage();
        if (exception instanceof SnipeItException) {
            // Connection details are for administrators; agents and customers get the short version.
            log.warn("Snipe-IT request failed: {}", message);
            message = "Snipe-IT did not complete the request. Refresh before trying again.";
        }
        return Response.status(exception.status()).type(MediaType.APPLICATION_JSON_TYPE).entity(Map.of("error", message)).build();
    }
}
