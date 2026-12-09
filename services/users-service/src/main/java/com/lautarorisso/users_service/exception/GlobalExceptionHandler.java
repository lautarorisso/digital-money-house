package com.lautarorisso.users_service.exception;

import com.lautarorisso.common.web.ApiError;
import com.lautarorisso.common.web.BaseExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Users-service errors; bad input, unknown routes and unexpected failures come from {@link BaseExceptionHandler}. */
@RestControllerAdvice
public class GlobalExceptionHandler extends BaseExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(ValidationException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError handleValidationException(ValidationException ex, HttpServletRequest request) {
    return error(HttpStatus.BAD_REQUEST, ex.getMessage(), request);
  }

  @ExceptionHandler(ForbiddenException.class)
  @ResponseStatus(HttpStatus.FORBIDDEN)
  public ApiError handleForbidden(ForbiddenException ex, HttpServletRequest request) {
    return error(HttpStatus.FORBIDDEN, ex.getMessage(), request);
  }

  @ExceptionHandler(ResourceNotFoundException.class)
  @ResponseStatus(HttpStatus.NOT_FOUND)
  public ApiError handleNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
    return error(HttpStatus.NOT_FOUND, ex.getMessage(), request);
  }

  @ExceptionHandler(ServiceUnavailableException.class)
  @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
  public ApiError handleServiceUnavailable(ServiceUnavailableException ex, HttpServletRequest request) {
    log.error("Downstream service unavailable on request {}", request.getRequestURI(), ex);
    return error(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), request);
  }
}
