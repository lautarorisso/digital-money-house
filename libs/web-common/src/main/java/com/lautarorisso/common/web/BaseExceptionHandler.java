package com.lautarorisso.common.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * The errors every service answers the same way: bad input, unknown routes and unexpected failures. Each service's
 * {@code @RestControllerAdvice} extends it and adds its own business exceptions with {@link #error}.
 */
public abstract class BaseExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(BaseExceptionHandler.class);

  /** An error body whose "error" field is the status' standard reason phrase. */
  protected static ApiError error(HttpStatus status, String message, HttpServletRequest request) {
    return ApiError.of(status.value(), status.getReasonPhrase(), message, request.getRequestURI());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError handleValidationErrors(MethodArgumentNotValidException ex, HttpServletRequest request) {
    String message = ex.getBindingResult().getFieldErrors().stream()
        .map(FieldError::getDefaultMessage)
        .collect(Collectors.joining("; "));
    return error(HttpStatus.BAD_REQUEST, message, request);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError handleUnreadableBody(HttpMessageNotReadableException ex, HttpServletRequest request) {
    return error(HttpStatus.BAD_REQUEST, "Malformed JSON request body", request);
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError handleArgumentTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
    String message = ex.getParameter().hasParameterAnnotation(RequestParam.class)
        ? "Invalid query parameter: " + ex.getName() : "Invalid path parameter";
    return error(HttpStatus.BAD_REQUEST, message, request);
  }

  @ExceptionHandler(NoResourceFoundException.class)
  @ResponseStatus(HttpStatus.NOT_FOUND)
  public ApiError handleNoResource(NoResourceFoundException ex, HttpServletRequest request) {
    return error(HttpStatus.NOT_FOUND, "Resource not found", request);
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
  public ApiError handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
    return error(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method not supported for this endpoint", request);
  }

  @ExceptionHandler(Exception.class)
  @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
  public ApiError handleUnexpected(Exception ex, HttpServletRequest request) {
    log.error("Unexpected error on request {}", request.getRequestURI(), ex);
    return error(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", request);
  }
}
