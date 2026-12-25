package com.hps.powerconnect;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FoundationController {
  private final JdbcClient db;

  public record CatalogView(String id, String name, String description, String version) {}

  FoundationController(JdbcClient db) {
    this.db = db;
  }

  @GetMapping("/api/health")
  Map<String, String> health() {
    db.sql("SELECT COUNT(*) FROM roles").query(Long.class).single();
    return Map.of("status", "UP", "application", "PowerConnect APIM", "version", "0.4.0");
  }

  @GetMapping("/api/foundation/summary")
  Map<String, Object> summary() {
    return Map.of(
        "database",
        "Connected",
        "accounts",
        count("accounts"),
        "pendingAccounts",
        db.sql("SELECT COUNT(*) FROM accounts WHERE account_status='INVITED'")
            .query(Long.class)
            .single(),
        "apis",
        count("api_catalog"),
        "roles",
        count("roles"),
        "auditEvents",
        count("audit_events"),
        "schemaVersion",
        "5",
        "eventContractVersion",
        "1",
        "deliveryStage",
        "Gateway and rate limiting");
  }

  @GetMapping("/api/foundation/catalog")
  List<CatalogView> catalog() {
    return db.sql(
            "SELECT c.id,c.api_name AS name,c.description,v.version_label AS version FROM"
                + " api_catalog c JOIN api_versions v ON v.api_id=c.id ORDER BY c.api_name")
        .query(
            (rs, n) ->
                new CatalogView(
                    rs.getString("id"),
                    rs.getString("name"),
                    rs.getString("description"),
                    rs.getString("version")))
        .list();
  }

  private long count(String table) {
    return db.sql("SELECT COUNT(*) FROM " + table).query(Long.class).single();
  }
}
