package com.hps.powerconnect;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApiKeyService {
  public record Key(
      String id,
      String label,
      String applicationName,
      String prefix,
      String ownerId,
      Instant expiresAt,
      Instant revokedAt,
      List<String> versionIds) {}

  public record Issued(Key key, String secret) {}

  private final JdbcClient db;
  private final CatalogService catalog;
  private final AccountStore accounts;
  private final AuditTrail audit;

  ApiKeyService(JdbcClient db, CatalogService catalog, AccountStore accounts, AuditTrail audit) {
    this.db = db;
    this.catalog = catalog;
    this.accounts = accounts;
    this.audit = audit;
  }

  List<Key> list() {
    return db.sql("SELECT * FROM api_keys ORDER BY created_at DESC")
        .query(
            (rs, n) ->
                new Key(
                    rs.getString("id"),
                    rs.getString("key_label"),
                    rs.getString("application_name"),
                    rs.getString("key_prefix"),
                    rs.getString("owner_id"),
                    rs.getTimestamp("expires_at") == null
                        ? null
                        : rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("revoked_at") == null
                        ? null
                        : rs.getTimestamp("revoked_at").toInstant(),
                    permissions(rs.getString("id"))))
        .list();
  }

  private List<String> permissions(String id) {
    return db.sql(
            "SELECT api_version_id FROM key_permissions WHERE key_id=:id ORDER BY api_version_id")
        .param("id", id)
        .query(String.class)
        .list();
  }

  private Key require(String id) {
    return list().stream()
        .filter(k -> k.id().equals(id))
        .findFirst()
        .orElseThrow(
            () -> new ApiException(HttpStatus.NOT_FOUND, "KEY_NOT_FOUND", "API key not found."));
  }

  @Transactional
  Issued issue(
      String actor,
      String label,
      String application,
      String owner,
      Instant expiry,
      List<String> versions) {
    if (expiry == null
        || !expiry.isAfter(Instant.now())
        || expiry.isAfter(Instant.now().plusSeconds(31536000)))
      throw ApiException.bad("INVALID_EXPIRY", "Choose an expiry within the next 365 days.");
    if (versions == null || versions.isEmpty() || versions.size() > 100)
      throw ApiException.bad("NO_PERMISSIONS", "Choose 1 to 100 API versions.");
    var account = accounts.require(owner);
    if (!account.status().equals("ACTIVE"))
      throw ApiException.bad("OWNER_INACTIVE", "Choose an active owner.");
    for (String version : versions) catalog.version(version);
    String id = UUID.randomUUID().toString(), secret = "pc_" + TokenSecrets.random();
    db.sql(
            "INSERT INTO"
                + " api_keys(id,owner_id,key_label,key_hash,key_prefix,expires_at,created_at,application_name)"
                + " VALUES"
                + " (:id,:owner,:label,:hash,:prefix,:expiry,CURRENT_TIMESTAMP,:application)")
        .param("id", id)
        .param("owner", owner)
        .param("label", label.trim())
        .param("hash", TokenSecrets.hash(secret))
        .param("prefix", secret.substring(0, 12))
        .param("expiry", Timestamp.from(expiry))
        .param("application", application.trim())
        .update();
    for (String version : versions.stream().distinct().toList())
      db.sql("INSERT INTO key_permissions(key_id,api_version_id) VALUES (:key,:version)")
          .param("key", id)
          .param("version", version)
          .update();
    audit.record(actor, "KEY_ISSUED", id, "API key issued with explicit version permissions");
    return new Issued(require(id), secret);
  }

  @Transactional
  Issued rotate(String actor, String id) {
    db.sql("SELECT id FROM api_keys WHERE id=:id FOR UPDATE")
        .param("id", id)
        .query(String.class)
        .optional()
        .orElseThrow(
            () -> new ApiException(HttpStatus.NOT_FOUND, "KEY_NOT_FOUND", "API key not found."));
    Key old = require(id);
    if (old.revokedAt() != null || !old.expiresAt().isAfter(Instant.now()))
      throw ApiException.bad("KEY_INACTIVE", "Only active keys can be rotated.");
    Issued next =
        issue(
            actor,
            old.label(),
            old.applicationName(),
            old.ownerId(),
            old.expiresAt(),
            old.versionIds());
    for (String version : old.versionIds()) {
      db.sql("UPDATE key_permissions SET (algorithm,quota,period_seconds,bucket_mark,bucket_units,admissions) = "
          + "(SELECT algorithm,quota,period_seconds,bucket_mark,bucket_units,admissions FROM key_permissions WHERE key_id=? AND api_version_id=?) "
          + "WHERE key_id=? AND api_version_id=?")
          .params(id, version, next.key().id(), version).update();
    }
    revoke(actor, id);
    return next;
  }

  @Transactional
  void revoke(String actor, String id) {
    require(id);
    db.sql("UPDATE api_keys SET revoked_at=CURRENT_TIMESTAMP WHERE id=:id AND revoked_at IS NULL")
        .param("id", id)
        .update();
    audit.record(actor, "KEY_REVOKED", id, "Gateway access revoked");
  }

  String authenticate(String raw, String version) {
    if (raw == null || raw.length() > 128)
      throw new ApiException(
          HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "A valid X-API-Key is required.");
    var owners =
        db.sql(
                "SELECT k.id FROM api_keys k JOIN accounts a ON a.id=k.owner_id JOIN"
                    + " key_permissions p ON p.key_id=k.id WHERE k.key_hash=:hash AND k.revoked_at"
                    + " IS NULL AND k.expires_at>CURRENT_TIMESTAMP AND a.account_status='ACTIVE'"
                    + " AND p.api_version_id=:version")
            .param("hash", TokenSecrets.hash(raw))
            .param("version", version)
            .query(String.class)
            .list();
    if (owners.isEmpty())
      throw new ApiException(
          HttpStatus.UNAUTHORIZED,
          "INVALID_API_KEY",
          "Key is invalid, expired, revoked or lacks API permission.");
    return owners.get(0);
  }
}
