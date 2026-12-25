package com.hps.powerconnect;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Stores policies and makes each read/decide/write operation one database transaction. */
@RestController
@RequestMapping("/api/rate-policies")
public class RatePolicies {
  record Input(
      @NotNull RateBudget.Algorithm algorithm,
      @Min(1) @Max(200) int quota,
      @Min(1) @Max(86400) int seconds) {}

  record Policy(String keyId, String versionId, String algorithm, int quota, int seconds) {}

  private record LockedKey(boolean revoked, Instant expiresAt) {
    boolean active(Instant now) {
      return !revoked && expiresAt != null && expiresAt.isAfter(now);
    }
  }

  private static final String TARGET = " WHERE key_id=:key AND api_version_id=:version";
  private final JdbcClient db;
  private final Clock clock;

  RatePolicies(JdbcClient db, Optional<Clock> clock) {
    this.db = db;
    this.clock = clock.orElseGet(Clock::systemUTC);
  }

  @GetMapping
  List<Policy> list() {
    return db.sql("""
            SELECT key_id, api_version_id, algorithm, quota, period_seconds
            FROM key_permissions WHERE algorithm IS NOT NULL ORDER BY key_id, api_version_id
            """)
        .query((row, index) -> new Policy(
            row.getString("key_id"), row.getString("api_version_id"),
            row.getString("algorithm"), row.getInt("quota"), row.getInt("period_seconds")))
        .list();
  }

  @PutMapping("/{key}/{version}")
  @Transactional
  void save(@PathVariable String key, @PathVariable String version, @Valid @RequestBody Input policy) {
    // Validate service calls too: bean validation only runs for incoming HTTP requests.
    try {
      if (policy == null) throw new IllegalArgumentException();
      RateBudget.validate(policy.algorithm(), policy.quota(), policy.seconds() * 1000L);
    } catch (IllegalArgumentException invalid) {
      throw ApiException.bad("INVALID_RATE_POLICY",
          "Choose an algorithm, 1 to 200 requests and a period of 1 to 86400 seconds.");
    }
    if (lockKey(key).isEmpty()) throw unknownPermission();
    int updated = db.sql("""
            UPDATE key_permissions SET algorithm=:algorithm, quota=:quota,
              period_seconds=:seconds, bucket_mark=-1, bucket_units=0, admissions=NULL
            """ + TARGET)
        .param("algorithm", policy.algorithm().name())
        .param("quota", policy.quota())
        .param("seconds", policy.seconds())
        .param("key", key)
        .param("version", version)
        .update();
    if (updated == 0) throw unknownPermission();
  }

  @DeleteMapping("/{key}/{version}")
  @Transactional
  void remove(@PathVariable String key, @PathVariable String version) {
    if (lockKey(key).isEmpty()) return;
    db.sql("""
            UPDATE key_permissions SET algorithm=NULL, quota=NULL, period_seconds=NULL,
              bucket_mark=-1, bucket_units=0, admissions=NULL
            """ + TARGET)
        .param("key", key)
        .param("version", version)
        .update();
  }

  @Transactional
  public RateBudget.Decision reserve(String key, String version) {
    try {
      // Rotation locks the key before copying its permissions. Use the same lock order
      // and recheck validity so an old request cannot spend quota after that copy.
      LockedKey lockedKey = lockKey(key).orElseThrow(RatePolicies::invalidKey);
      if (!lockedKey.active(clock.instant())) throw invalidKey();

      RateBudget.Decision decision = db.sql("""
              SELECT algorithm, quota, period_seconds, bucket_mark, bucket_units, admissions
              FROM key_permissions
              """ + TARGET + " FOR UPDATE")
          .param("key", key)
          .param("version", version)
          .query((row, index) -> {
            String name = row.getString("algorithm");
            if (name == null) return new RateBudget.Decision(true, 0, null);
            var algorithm = RateBudget.Algorithm.valueOf(name);
            var state = new RateBudget.State(
                row.getLong("bucket_mark"), row.getLong("bucket_units"),
                row.getString("admissions"));
            return RateBudget.decide(algorithm, row.getInt("quota"),
                row.getLong("period_seconds") * 1000L, state, clock.millis());
          })
          .optional()
          .orElseThrow(RatePolicies::invalidKey);

      if (decision.state() != null) {
        RateBudget.State state = decision.state();
        // A rejection can still update refill/drain time; it never spends a request.
        db.sql("""
                UPDATE key_permissions SET bucket_mark=:mark, bucket_units=:units,
                  admissions=:admissions
                """ + TARGET)
            .param("mark", state.mark())
            .param("units", state.units())
            .param("admissions", state.admissions(), Types.VARCHAR)
            .param("key", key)
            .param("version", version)
            .update();
      }
      return decision;
    } catch (IllegalArgumentException | ArithmeticException | DataAccessException failure) {
      // A broken policy or unavailable store must never grant an uncounted request.
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "RATE_LIMIT_UNAVAILABLE",
          "Rate limiting is temporarily unavailable.");
    }
  }

  private Optional<LockedKey> lockKey(String key) {
    return db.sql("SELECT revoked_at, expires_at FROM api_keys WHERE id=:key FOR UPDATE")
        .param("key", key)
        .query((row, index) -> {
          var expiry = row.getTimestamp("expires_at");
          return new LockedKey(row.getTimestamp("revoked_at") != null,
              expiry == null ? null : expiry.toInstant());
        })
        .optional();
  }

  private static ApiException unknownPermission() {
    return ApiException.bad("UNKNOWN_PERMISSION", "Select a version permitted for this key.");
  }

  private static ApiException invalidKey() {
    return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY",
        "Key is invalid, expired, revoked or lacks API permission.");
  }
}
