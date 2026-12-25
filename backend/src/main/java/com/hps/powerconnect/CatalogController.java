package com.hps.powerconnect;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/catalog")
public class CatalogController {
  public record ApiInput(
      @NotBlank @Size(max = 100) String name,
      @Size(max = 500) String description,
      boolean enabled) {}

  public record VersionInput(
      @NotBlank @Size(max = 40) String label,
      @NotBlank @Size(max = 1000) String upstreamUrl,
      boolean enabled,
      @Min(100) @Max(30000) int timeoutMs,
      @Size(max = 4000) String openapiDocument) {}

  private final CatalogService service;
  private final CatalogImportService importer;

  CatalogController(CatalogService service, CatalogImportService importer) {
    this.service = service;
    this.importer = importer;
  }

  @GetMapping
  List<CatalogService.Api> list() {
    return service.list();
  }

  @PostMapping("/import")
  CatalogImportService.Result importCatalogue(
      @AuthenticationPrincipal Jwt jwt,
      @RequestBody List<CatalogImportService.Entry> entries) {
    return importer.importEntries(jwt.getSubject(), entries);
  }

  @PostMapping
  CatalogService.Api create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ApiInput r) {
    return service.save(jwt.getSubject(), null, r.name(), r.description(), r.enabled());
  }

  @PutMapping("/{id}")
  CatalogService.Api update(
      @AuthenticationPrincipal Jwt jwt, @PathVariable String id, @Valid @RequestBody ApiInput r) {
    return service.save(jwt.getSubject(), id, r.name(), r.description(), r.enabled());
  }

  @DeleteMapping("/{id}")
  void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    service.delete(jwt.getSubject(), id);
  }

  @GetMapping("/{id}/versions")
  List<CatalogService.Version> versions(@PathVariable String id) {
    return service.versions(id);
  }

  @PostMapping("/{id}/versions")
  CatalogService.Version addVersion(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable String id,
      @Valid @RequestBody VersionInput r) {
    return service.saveVersion(
        jwt.getSubject(),
        id,
        null,
        r.label(),
        r.upstreamUrl(),
        r.enabled(),
        r.timeoutMs(),
        r.openapiDocument());
  }

  @PutMapping("/{id}/versions/{version}")
  CatalogService.Version updateVersion(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable String id,
      @PathVariable String version,
      @Valid @RequestBody VersionInput r) {
    return service.saveVersion(
        jwt.getSubject(),
        id,
        version,
        r.label(),
        r.upstreamUrl(),
        r.enabled(),
        r.timeoutMs(),
        r.openapiDocument());
  }

  @DeleteMapping("/{id}/versions/{version}")
  void deleteVersion(
      @AuthenticationPrincipal Jwt jwt, @PathVariable String id, @PathVariable String version) {
    if (!service.version(version).apiId().equals(id))
      throw ApiException.bad("WRONG_API", "Version belongs to another API.");
    service.deleteVersion(jwt.getSubject(), version);
  }
}
