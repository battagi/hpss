package com.hps.powerconnect;

import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogService {
  public record Api(String id, String name, String description, boolean enabled) {}

  public record Version(
      String id,
      String apiId,
      String label,
      String upstreamUrl,
      boolean enabled,
      int timeoutMs,
      String openapiDocument) {}

  private final JdbcClient db;
  private final AuditTrail audit;
  private final List<String> allowedOrigins;

  CatalogService(
      JdbcClient db,
      AuditTrail audit,
      @Value("${apim.gateway.allowed-origins:http://localhost:9099}") List<String> origins) {
    this.db = db;
    this.audit = audit;
    this.allowedOrigins = origins;
  }

  List<Api> list() {
    return db.sql("SELECT * FROM api_catalog ORDER BY api_name")
        .query(
            (rs, n) ->
                new Api(
                    rs.getString("id"),
                    rs.getString("api_name"),
                    rs.getString("description"),
                    rs.getInt("enabled") == 1))
        .list();
  }

  List<Version> versions(String api) {
    return db.sql("SELECT * FROM api_versions WHERE api_id=:id ORDER BY version_label")
        .param("id", api)
        .query(
            (rs, n) ->
                new Version(
                    rs.getString("id"),
                    rs.getString("api_id"),
                    rs.getString("version_label"),
                    rs.getString("upstream_url"),
                    rs.getInt("enabled") == 1,
                    rs.getInt("timeout_ms"),
                    rs.getString("openapi_document")))
        .list();
  }

  Version version(String id) {
    String api =
        db.sql("SELECT api_id FROM api_versions WHERE id=:id")
            .param("id", id)
            .query(String.class)
            .optional()
            .orElseThrow(
                () ->
                    new ApiException(
                        HttpStatus.NOT_FOUND, "ROUTE_NOT_FOUND", "API version not found."));
    return versions(api).stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
  }

  @Transactional
  Api save(String actor, String id, String name, String description, boolean enabled) {
    boolean create = id == null;
    if (create) id = UUID.randomUUID().toString();
    int affected =
        db.sql(
                create
                    ? "INSERT INTO api_catalog(id,api_name,description,enabled,created_at) VALUES"
                        + " (:id,:name,:description,:enabled,CURRENT_TIMESTAMP)"
                    : "UPDATE api_catalog SET"
                        + " api_name=:name,description=:description,enabled=:enabled WHERE"
                        + " id=:id")
            .param("id", id)
            .param("name", name.trim())
            .param("description", description)
            .param("enabled", enabled ? 1 : 0)
            .update();
    if (affected == 0)
      throw new ApiException(HttpStatus.NOT_FOUND, "API_NOT_FOUND", "API not found.");
    audit.record(
        actor, create ? "API_CREATED" : "API_UPDATED", id, "Catalogue configuration changed");
    return new Api(id, name.trim(), description, enabled);
  }

  @Transactional
  Version saveVersion(
      String actor,
      String api,
      String id,
      String label,
      String url,
      boolean enabled,
      int timeout,
      String spec) {
    db.sql("SELECT id FROM api_catalog WHERE id=:id FOR UPDATE")
        .param("id", api)
        .query(String.class)
        .optional()
        .orElseThrow(
            () -> new ApiException(HttpStatus.NOT_FOUND, "API_NOT_FOUND", "API not found."));
    validateOrigin(url);
    if (timeout < 100 || timeout > 30000)
      throw ApiException.bad("INVALID_TIMEOUT", "Timeout must be 100 to 30000 ms.");
    if (spec != null && !spec.isBlank()) {
      try {
        var tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(spec);
        if (!tree.has("openapi") && !tree.has("swagger")) throw new IllegalArgumentException();
      } catch (Exception ex) {
        throw ApiException.bad("INVALID_OPENAPI", "Supply an OpenAPI JSON document.");
      }
    }
    boolean create = id == null;
    if (create) id = UUID.randomUUID().toString();
    else if (!version(id).apiId().equals(api))
      throw ApiException.bad("WRONG_API", "Version belongs to another API.");
    String name =
        db.sql("SELECT api_name FROM api_catalog WHERE id=:id")
            .param("id", api)
            .query(String.class)
            .single();
    Long legacy =
        create
            ? null
            : db.sql("SELECT legacy_service_id FROM api_versions WHERE id=:id")
                .param("id", id)
                .query(Long.class)
                .optional()
                .orElse(null);
    if (legacy == null) {
      var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
      db.sql(
              "INSERT INTO"
                  + " API_M_SERVICE_UNITS(WEB_SERVICE_NAME,WEB_SERVICE_VERSION,WEB_SERVICE_URL,DESTINATION_URI,DATE_CREATE,DATE_MODIF)"
                  + " VALUES (:name,:label,:route,:url,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)")
          .param("name", name)
          .param("label", label)
          .param("route", "/gateway/" + id)
          .param("url", url)
          .update(key, "ID");
      legacy = key.getKey().longValue();
    } else {
      db.sql(
              "UPDATE API_M_SERVICE_UNITS SET"
                  + " WEB_SERVICE_NAME=:name,WEB_SERVICE_VERSION=:label,DESTINATION_URI=:url,DATE_MODIF=CURRENT_TIMESTAMP"
                  + " WHERE ID=:id")
          .param("name", name)
          .param("label", label)
          .param("url", url)
          .param("id", legacy)
          .update();
    }
    db.sql(
            create
                ? "INSERT INTO"
                      + " api_versions(id,api_id,version_label,upstream_url,enabled,timeout_ms,openapi_document,legacy_service_id)"
                      + " VALUES (:id,:api,:label,:url,:enabled,:timeout,:spec,:legacy)"
                : "UPDATE api_versions SET"
                      + " version_label=:label,upstream_url=:url,enabled=:enabled,timeout_ms=:timeout,openapi_document=:spec,legacy_service_id=:legacy"
                      + " WHERE id=:id AND api_id=:api")
        .param("id", id)
        .param("api", api)
        .param("label", label.trim())
        .param("url", url.replaceAll("/$", ""))
        .param("enabled", enabled ? 1 : 0)
        .param("timeout", timeout)
        .param("spec", spec)
        .param("legacy", legacy)
        .update();
    audit.record(
        actor, create ? "VERSION_CREATED" : "VERSION_UPDATED", id, "Route configuration changed");
    return version(id);
  }

  @Transactional
  void deleteVersion(String actor, String id) {
    version(id);
    long dependencies =
        db.sql(
                "SELECT (SELECT COUNT(*) FROM key_permissions WHERE api_version_id=:id)+(SELECT"
                    + " COUNT(*) FROM request_events WHERE api_version_id=:id)+(SELECT COUNT(*)"
                    + " FROM usage_policies WHERE api_version_id=:id)+(SELECT COUNT(*) FROM"
                    + " access_rules WHERE api_version_id=:id) FROM roles WHERE role_name='ADMIN'")
            .param("id", id)
            .query(Long.class)
            .single();
    if (dependencies > 0)
      throw ApiException.bad(
          "VERSION_IN_USE", "Version has keys, events or policies. Disable it to retain history.");
    Long legacy =
        db.sql("SELECT legacy_service_id FROM api_versions WHERE id=:id")
            .param("id", id)
            .query(Long.class)
            .optional()
            .orElse(null);
    db.sql("DELETE FROM api_versions WHERE id=:id").param("id", id).update();
    if (legacy != null)
      db.sql("DELETE FROM API_M_SERVICE_UNITS WHERE ID=:id").param("id", legacy).update();
    audit.record(actor, "VERSION_DELETED", id, "Unused version deleted");
  }

  @Transactional
  void delete(String actor, String id) {
    db.sql("SELECT id FROM api_catalog WHERE id=:id FOR UPDATE")
        .param("id", id)
        .query(String.class)
        .optional()
        .orElseThrow(
            () -> new ApiException(HttpStatus.NOT_FOUND, "API_NOT_FOUND", "API not found."));
    if (!versions(id).isEmpty())
      throw ApiException.bad("API_IN_USE", "Remove unused versions first, or disable this API.");
    db.sql("DELETE FROM api_catalog WHERE id=:id").param("id", id).update();
    audit.record(actor, "API_DELETED", id, "Unused API deleted");
  }

  void validateOrigin(String value) {
    try {
      if (value.length() > 255) throw new IllegalArgumentException();
      URI uri = URI.create(value);
      if (!List.of("http", "https").contains(uri.getScheme())
          || uri.getHost() == null
          || uri.getRawUserInfo() != null
          || uri.getRawQuery() != null
          || uri.getRawFragment() != null) throw new IllegalArgumentException();
      String origin = uri.getScheme() + "://" + uri.getRawAuthority();
      if (!allowedOrigins.contains(origin)) throw new IllegalArgumentException();
    } catch (Exception e) {
      throw ApiException.bad(
          "UPSTREAM_NOT_ALLOWED",
          "Upstream must use an explicitly permitted origin, with no credentials, query or"
              + " fragment.");
    }
  }
}
