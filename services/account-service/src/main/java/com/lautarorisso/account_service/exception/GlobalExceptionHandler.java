package com.lautarorisso.account_service.exception;

import com.lautarorisso.common.web.ApiError;
import com.lautarorisso.common.web.BaseExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Account-service errors; bad input, unknown routes and unexpected failures come from {@link BaseExceptionHandler}. */
@RestControllerAdvice
public class GlobalExceptionHandler extends BaseExceptionHandler {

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

  /** 410 is this API's answer to "not enough balance". */
  @ExceptionHandler(InsufficientFundsException.class)
  @ResponseStatus(HttpStatus.GONE)
  public ApiError handleInsufficientFunds(InsufficientFundsException ex, HttpServletRequest request) {
    return error(HttpStatus.GONE, ex.getMessage(), request);
  }

  @ExceptionHandler(ConflictException.class)
  @ResponseStatus(HttpStatus.CONFLICT)
  public ApiError handleConflict(ConflictException ex, HttpServletRequest request) {
    return error(HttpStatus.CONFLICT, ex.getMessage(), request);
  }
}
