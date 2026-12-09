package com.lautarorisso.common.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;

/** Writes an {@link ApiError} from a security filter, where no controller advice runs (401 and 403). */
public final class ApiErrorWriter {

  private ApiErrorWriter() {
  }

  public static void write(HttpServletResponse response, ObjectMapper objectMapper,
      int status, String error, String message, String path) throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), ApiError.of(status, error, message, path));
  }
}
