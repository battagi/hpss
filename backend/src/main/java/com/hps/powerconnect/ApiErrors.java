package com.hps.powerconnect;

import java.time.Instant;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiErrors {
  @ExceptionHandler(ApiException.class)
  ResponseEntity<Map<String, Object>> api(ApiException e) {
    return ResponseEntity.status(e.status).body(body(e.code, e.getMessage()));
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<Map<String, Object>> validation(MethodArgumentNotValidException e) {
    var errors =
        e.getBindingResult().getFieldErrors().stream()
            .map(f -> f.getField() + ": " + f.getDefaultMessage())
            .distinct()
            .toList();
    var result = body("VALIDATION_FAILED", "Check the highlighted fields.");
    result.put("details", errors);
    return ResponseEntity.badRequest().body(result);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<Map<String, Object>> malformed() {
    return ResponseEntity.badRequest()
        .body(body("INVALID_JSON", "A valid JSON request is required."));
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<Map<String, Object>> conflict() {
    return ResponseEntity.status(409)
        .body(body("CONFLICT", "The operation conflicts with existing data."));
  }

  static java.util.HashMap<String, Object> body(String code, String message) {
    var result = new java.util.HashMap<String, Object>();
    result.put("code", code);
    result.put("message", message);
    result.put("timestamp", Instant.now().toString());
    return result;
  }
}
