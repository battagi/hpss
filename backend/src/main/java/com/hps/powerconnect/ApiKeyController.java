package com.hps.powerconnect;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/keys")
public class ApiKeyController {
  public record Input(
      @NotBlank @Size(max = 100) String label,
      @NotBlank @Size(max = 100) String applicationName,
      @NotBlank String ownerId,
      @NotNull Instant expiresAt,
      @NotEmpty @Size(max = 100) List<String> versionIds) {}

  private final ApiKeyService service;

  ApiKeyController(ApiKeyService service) {
    this.service = service;
  }

  @GetMapping
  List<ApiKeyService.Key> list() {
    return service.list();
  }

  @PostMapping
  ApiKeyService.Issued issue(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody Input r,
      jakarta.servlet.http.HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
    return service.issue(
        jwt.getSubject(),
        r.label(),
        r.applicationName(),
        r.ownerId(),
        r.expiresAt(),
        r.versionIds());
  }

  @PostMapping("/{id}/rotate")
  ApiKeyService.Issued rotate(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable String id,
      jakarta.servlet.http.HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
    return service.rotate(jwt.getSubject(), id);
  }

  @PostMapping("/{id}/revoke")
  void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    service.revoke(jwt.getSubject(), id);
  }
}
