package com.hps.powerconnect;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registers catalogue metadata without replacing routes already configured by administrators. */
@Service
public class CatalogImportService {
  public record Entry(
      String name,
      String description,
      String version,
      String upstreamUrl,
      String openapiDocument) {}

  public record Result(int processed, int apisCreated, int versionsCreated, int skipped) {}

  private final JdbcClient db;
  private final AuditTrail audit;
  private final ObjectMapper json;

  CatalogImportService(JdbcClient db, AuditTrail audit, ObjectMapper json) {
    this.db = db;
    this.audit = audit;
    this.json = json;
  }

  @Transactional
  public Result importEntries(String actor, List<Entry> entries) {
    if (entries == null || entries.isEmpty() || entries.size() > 10000)
      throw ApiException.bad("INVALID_CATALOG_IMPORT", "Supply 1 to 10000 catalogue entries.");
    // Validate the complete batch before changing anything. The transaction also covers SQL errors.
    var validated = new ArrayList<Entry>(entries.size());
    var identities = new HashMap<String, Entry>();
    for (int i = 0; i < entries.size(); i++) {
      var entry = validate(entries.get(i), i + 1);
      String identity = entry.name().toLowerCase(Locale.ROOT) + "\u0000" + entry.version();
      var previous = identities.putIfAbsent(identity, entry);
      if (previous != null
          && (!Objects.equals(previous.description(), entry.description())
              || !previous.upstreamUrl().equals(entry.upstreamUrl())
              || !Objects.equals(previous.openapiDocument(), entry.openapiDocument())))
        throw invalid(i + 1, "Conflicting entries for the same API name and version family.");
      validated.add(entry);
    }

    // A pre-existing singleton row serializes imports on both H2 and Oracle. Natural-key lookup
    // remains case-insensitive without changing the schema or administrator-created identifiers.
    db.sql("SELECT role_name FROM roles WHERE role_name='ADMIN' FOR UPDATE")
        .query(String.class)
        .single();
    int apisCreated = 0, versionsCreated = 0;
    for (Entry entry : validated) {
      var matchingApis =
          db.sql("SELECT id FROM api_catalog WHERE LOWER(TRIM(api_name))=:name")
              .param("name", entry.name().toLowerCase(Locale.ROOT))
              .query(String.class)
              .list();
      if (matchingApis.size() > 1)
        throw ApiException.bad(
            "AMBIGUOUS_CATALOG_API", "Existing catalogue contains duplicate names: " + entry.name());
      String apiId;
      if (matchingApis.isEmpty()) {
        apiId = UUID.randomUUID().toString();
        db.sql(
                "INSERT INTO api_catalog(id,api_name,description,enabled,created_at)"
                    + " VALUES (:id,:name,:description,1,CURRENT_TIMESTAMP)")
            .param("id", apiId)
            .param("name", entry.name())
            .param("description", entry.description())
            .update();
        audit.record(actor, "API_CREATED", apiId, "Imported catalogue entry");
        apisCreated++;
      } else apiId = matchingApis.get(0);

      var labels =
          db.sql("SELECT version_label FROM api_versions WHERE api_id=:api")
              .param("api", apiId)
              .query(String.class)
              .list();
      if (labels.stream().anyMatch(label -> canonicalVersion(label).equals(entry.version())))
        continue;

      String versionId = UUID.randomUUID().toString();
      String storedName =
          db.sql("SELECT api_name FROM api_catalog WHERE id=:id")
              .param("id", apiId)
              .query(String.class)
              .single();
      var legacyKey = new GeneratedKeyHolder();
      db.sql(
              "INSERT INTO API_M_SERVICE_UNITS"
                  + " (WEB_SERVICE_NAME,WEB_SERVICE_VERSION,WEB_SERVICE_URL,DESTINATION_URI,DATE_CREATE,DATE_MODIF)"
                  + " VALUES (:name,:version,:route,:url,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)")
          .param("name", storedName)
          .param("version", entry.version())
          .param("route", "/gateway/" + versionId)
          .param("url", entry.upstreamUrl())
          .update(legacyKey, "ID");
      db.sql(
              "INSERT INTO api_versions"
                  + " (id,api_id,version_label,upstream_url,enabled,timeout_ms,openapi_document,legacy_service_id)"
                  + " VALUES (:id,:api,:version,:url,1,5000,:spec,:legacy)")
          .param("id", versionId)
          .param("api", apiId)
          .param("version", entry.version())
          .param("url", entry.upstreamUrl())
          .param("spec", entry.openapiDocument())
          .param("legacy", legacyKey.getKey().longValue())
          .update();
      audit.record(actor, "VERSION_CREATED", versionId, "Imported catalogue route");
      versionsCreated++;
    }
    return new Result(entries.size(), apisCreated, versionsCreated, entries.size() - versionsCreated);
  }

  private Entry validate(Entry entry, int row) {
    if (entry == null) throw invalid(row, "Entry must be an object.");
    String name = required(entry.name(), 100, row, "name");
    String version = canonicalVersion(required(entry.version(), 40, row, "version"));
    if (!List.of("v3.5", "v4").contains(version))
      throw invalid(row, "Version family must be v3.5 or v4.");
    String url = required(entry.upstreamUrl(), 255, row, "upstreamUrl");
    if (entry.description() != null && entry.description().length() > 500)
      throw invalid(row, "Description exceeds 500 characters.");
    try {
      URI uri = URI.create(url);
      if (!List.of("http", "https").contains(uri.getScheme())
          || uri.getHost() == null
          || uri.getRawUserInfo() != null
          || uri.getRawQuery() != null
          || uri.getRawFragment() != null
          || uri.getPort() == 0
          || uri.getPort() > 65535)
        throw new IllegalArgumentException();
    } catch (IllegalArgumentException ex) {
      throw invalid(row, "Upstream URL must be HTTP(S), without credentials, query or fragment.");
    }
    String spec = entry.openapiDocument();
    if (spec != null && spec.length() > 4000)
      throw invalid(row, "OpenAPI JSON exceeds 4000 characters.");
    if (spec != null && !spec.isBlank()) {
      try {
        var document = json.readTree(spec);
        if (document == null
            || !document.isObject()
            || (!document.has("openapi") && !document.has("swagger")))
          throw new IllegalArgumentException();
      } catch (Exception ex) {
        throw invalid(row, "Supply an OpenAPI JSON document.");
      }
    } else spec = null;
    return new Entry(name, entry.description(), version, url.replaceAll("/$", ""), spec);
  }

  private static String required(String value, int max, int row, String field) {
    if (value == null || value.isBlank() || value.trim().length() > max)
      throw invalid(row, field + " must contain 1 to " + max + " characters.");
    return value.trim();
  }

  static String canonicalVersion(String label) {
    String result = label.trim().toLowerCase(Locale.ROOT);
    if (result.equals("3.5")) return "v3.5";
    if (result.equals("4")) return "v4";
    return result;
  }

  private static ApiException invalid(int row, String message) {
    return ApiException.bad("INVALID_CATALOG_IMPORT", "Entry " + row + ": " + message);
  }
}
