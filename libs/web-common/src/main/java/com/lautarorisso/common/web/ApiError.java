package com.lautarorisso.common.web;

import java.time.LocalDateTime;

/** The JSON body of every error the services return. */
public record ApiError(
    LocalDateTime timestamp,
    int status,
    String error,
    String message,
    String path
) {

  public static ApiError of(int status, String error, String message, String path) {
    return new ApiError(LocalDateTime.now(), status, error, message, path);
  }
}
