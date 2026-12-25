package com.hps.powerconnect;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JwtSessions {
  public record Issued(
      String accessToken, long expiresIn, AccountStore.UserView user, String refreshToken) {}

  private final JdbcClient db;
  private final JwtEncoder encoder;
  private final AccountStore accounts;
  private final String issuer, audience;
  private final Duration accessTtl, refreshTtl;

  JwtSessions(
      JdbcClient db,
      JwtEncoder encoder,
      AccountStore accounts,
      @Value("${apim.issuer}") String issuer,
      @Value("${apim.audience}") String audience,
      @Value("${apim.access-ttl}") Duration accessTtl,
      @Value("${apim.refresh-ttl}") Duration refreshTtl) {
    this.db = db;
    this.encoder = encoder;
    this.accounts = accounts;
    this.issuer = issuer;
    this.audience = audience;
    this.accessTtl = accessTtl;
    this.refreshTtl = refreshTtl;
  }

  @Transactional
  Issued issue(AccountStore.Account account) {
    String sid = UUID.randomUUID().toString(),
        jti = UUID.randomUUID().toString(),
        refresh = TokenSecrets.random();
    db.sql(
            "INSERT INTO auth_sessions(id,account_id,access_id,refresh_hash,expires_at,created_at)"
                + " VALUES (:id,:account,:jti,:hash,:expiry,CURRENT_TIMESTAMP)")
        .param("id", sid)
        .param("account", account.id())
        .param("jti", jti)
        .param("hash", TokenSecrets.hash(refresh))
        .param("expiry", Timestamp.from(Instant.now().plus(refreshTtl)))
        .update();
    return encode(account, sid, jti, refresh);
  }

  @Transactional
  Issued refresh(String raw) {
    if (raw == null || raw.length() > 128) throw ApiException.unauthorized();
    String owner =
        db.sql("SELECT account_id FROM auth_sessions WHERE refresh_hash=:hash")
            .param("hash", TokenSecrets.hash(raw))
            .query(String.class)
            .optional()
            .orElseThrow(ApiException::unauthorized);
    accounts.lock(owner);
    var rows =
        db.sql(
                "SELECT id,account_id,expires_at,revoked FROM auth_sessions WHERE"
                    + " refresh_hash=:hash FOR UPDATE")
            .param("hash", TokenSecrets.hash(raw))
            .query(
                (rs, n) ->
                    new Session(
                        rs.getString("id"),
                        rs.getString("account_id"),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getInt("revoked") == 1))
            .list();
    if (rows.isEmpty()) throw ApiException.unauthorized();
    var session = rows.get(0);
    var account = accounts.require(session.accountId());
    if (session.revoked()
        || !session.expiresAt().isAfter(Instant.now())
        || !account.status().equals("ACTIVE")
        || !account.emailVerified()) throw ApiException.unauthorized();
    String jti = UUID.randomUUID().toString(), refresh = TokenSecrets.random();
    db.sql("UPDATE auth_sessions SET access_id=:jti,refresh_hash=:hash WHERE id=:id")
        .param("jti", jti)
        .param("hash", TokenSecrets.hash(refresh))
        .param("id", session.id())
        .update();
    return encode(account, session.id(), jti, refresh);
  }

  boolean live(Jwt jwt) {
    try {
      String sid = jwt.getClaimAsString("sid");
      if (jwt.getId() == null || jwt.getSubject() == null || sid == null) return false;
      return db.sql(
                  "SELECT COUNT(*) FROM auth_sessions s JOIN accounts a ON a.id=s.account_id WHERE"
                      + " s.id=:sid AND s.access_id=:jti AND s.account_id=:account AND s.revoked=0"
                      + " AND s.expires_at>CURRENT_TIMESTAMP AND a.account_status='ACTIVE' AND"
                      + " a.email_verified=1")
              .param("sid", sid)
              .param("jti", jwt.getId())
              .param("account", jwt.getSubject())
              .query(Long.class)
              .single()
          == 1;
    } catch (RuntimeException e) {
      return false;
    }
  }

  void revoke(String account, String sid) {
    db.sql("UPDATE auth_sessions SET revoked=1 WHERE account_id=:account AND id=:sid")
        .param("account", account)
        .param("sid", sid)
        .update();
  }

  void revokeAll(String account) {
    db.sql("UPDATE auth_sessions SET revoked=1 WHERE account_id=:id").param("id", account).update();
  }

  private Issued encode(AccountStore.Account account, String sid, String jti, String refresh) {
    Instant now = Instant.now();
    var claims =
        JwtClaimsSet.builder()
            .issuer(issuer)
            .audience(List.of(audience))
            .subject(account.id())
            .id(jti)
            .issuedAt(now)
            .notBefore(now)
            .expiresAt(now.plus(accessTtl))
            .claim("sid", sid)
            .build();
    String token =
        encoder
            .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    return new Issued(token, accessTtl.toSeconds(), account.view(), refresh);
  }

  private record Session(String id, String accountId, Instant expiresAt, boolean revoked) {}
}
