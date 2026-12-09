package com.lautarorisso.api_gateway;

import com.lautarorisso.common.web.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(NoResourceFoundException.class)
  @ResponseStatus(HttpStatus.NOT_FOUND)
  public ApiError handleNoResource(NoResourceFoundException ex, HttpServletRequest request) {
    return new ApiError(LocalDateTime.now(), HttpStatus.NOT_FOUND.value(),
        "Not Found", "Resource not found", request.getRequestURI());
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
  public ApiError handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
    return new ApiError(LocalDateTime.now(), HttpStatus.METHOD_NOT_ALLOWED.value(),
        "Method Not Allowed", "HTTP method not supported for this endpoint", request.getRequestURI());
  }

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<ApiError> handleResponseStatus(ResponseStatusException ex, HttpServletRequest request) {
    int status = ex.getStatusCode().value();
    return ResponseEntity.status(status).body(new ApiError(LocalDateTime.now(), status,
        ex.getReason() != null ? ex.getReason() : "Error", ex.getMessage(), request.getRequestURI()));
  }

  /**
   * The route's service is not registered yet (it is starting, or restarting) or its last known address stopped
   * answering. That is temporary, so callers get 503 and can retry, not a 500.
   */
  @ExceptionHandler({HttpStatusCodeException.class, ResourceAccessException.class})
  public ResponseEntity<ApiError> handleUnavailableService(Exception ex, HttpServletRequest request) {
    if (ex instanceof HttpStatusCodeException statusError && statusError.getStatusCode().value() != 503) {
      return handleUnexpectedEntity(ex, request);
    }
    log.warn("Service unavailable for {}: {}", request.getRequestURI(), ex.getMessage());
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ApiError(LocalDateTime.now(),
        HttpStatus.SERVICE_UNAVAILABLE.value(), "Service Unavailable",
        "The service is starting, try again in a few seconds", request.getRequestURI()));
  }

  private ResponseEntity<ApiError> handleUnexpectedEntity(Exception ex, HttpServletRequest request) {
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(handleUnexpected(ex, request));
  }

  @ExceptionHandler(Exception.class)
  @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
  public ApiError handleUnexpected(Exception ex, HttpServletRequest request) {
    log.error("Unexpected error on request {}", request.getRequestURI(), ex);
    return new ApiError(LocalDateTime.now(), HttpStatus.INTERNAL_SERVER_ERROR.value(),
        "Internal Server Error", "An unexpected error occurred", request.getRequestURI());
  }
}