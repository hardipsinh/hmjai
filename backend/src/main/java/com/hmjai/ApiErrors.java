package com.hmjai;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
public class ApiErrors {
  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, String>> api(ApiException error) {
    return ResponseEntity.status(error.status == 499 ? 408 : error.status)
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .body(Map.of("code", error.code, "message", error.getMessage()));
  }
}
