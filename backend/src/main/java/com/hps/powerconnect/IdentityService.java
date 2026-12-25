package com.hps.powerconnect;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityService {
  private final AccountStore accounts;
  private final PasswordEncoder passwords;
  private final JwtSessions sessions;
  private final JdbcClient db;
  private final MailDelivery mail;
  private final AuditTrail audit;
  private final String frontend, dummyHash;
  private final Duration resetTtl;

  IdentityService(
      AccountStore accounts,
      PasswordEncoder passwords,
      JwtSessions sessions,
      JdbcClient db,
      MailDelivery mail,
      AuditTrail audit,
      @Value("${apim.frontend-url}") String frontend,
      @Value("${apim.reset-ttl}") Duration resetTtl) {
    this.accounts = accounts;
    this.passwords = passwords;
    this.sessions = sessions;
    this.db = db;
    this.mail = mail;
    this.audit = audit;
    java.net.URI frontendUri;
    try {
      frontendUri = java.net.URI.create(frontend);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("FRONTEND_URL must be the browser-accessible frontend URL.");
    }
    if ((!"http".equals(frontendUri.getScheme()) && !"https".equals(frontendUri.getScheme()))
        || frontendUri.getHost() == null || frontendUri.getUserInfo() != null
        || frontendUri.getQuery() != null || frontendUri.getFragment() != null)
      throw new IllegalArgumentException("FRONTEND_URL must be the browser-accessible frontend URL.");
    this.frontend = frontend.replaceAll("/+$", "");
    this.resetTtl = resetTtl;
    this.dummyHash = passwords.encode(TokenSecrets.random());
  }

  @Transactional(noRollbackFor = ApiException.class)
  JwtSessions.Issued login(String email, String password) {
    var found = accounts.byEmail(email);
    if (found.isEmpty()) {
      passwords.matches(password, dummyHash);
      throw ApiException.unauthorized();
    }
    accounts.lock(found.get().id());
    var account = accounts.require(found.get().id());
    if (account.lockedUntil() != null && account.lockedUntil().isAfter(Instant.now())) {
      passwords.matches(password, dummyHash);
      throw ApiException.unauthorized();
    }
    if (!passwords.matches(password, account.passwordHash())) {
      int attempts = account.lockedUntil() != null ? 1 : account.failedAttempts() + 1;
      db.sql("UPDATE accounts SET failed_attempts=:attempts,locked_until=:locked WHERE id=:id")
          .param("attempts", attempts)
          .param(
              "locked",
              attempts >= 5 ? Timestamp.from(Instant.now().plus(Duration.ofMinutes(10))) : null)
          .param("id", account.id())
          .update();
      throw ApiException.unauthorized();
    }
    db.sql("UPDATE accounts SET failed_attempts=0,locked_until=NULL WHERE id=:id")
        .param("id", account.id())
        .update();
    if (!account.emailVerified())
      throw new ApiException(
          org.springframework.http.HttpStatus.FORBIDDEN,
          "EMAIL_NOT_VERIFIED",
          "Verify your email address before signing in.");
    if (!account.status().equals("ACTIVE"))
      throw new ApiException(
          org.springframework.http.HttpStatus.FORBIDDEN,
          "ACCOUNT_NOT_ACTIVE",
          "Your account is invited or disabled. Contact your administrator.");
    audit.record(account.id(), "LOGIN", account.id(), "Session opened");
    return sessions.issue(account);
  }

  @Transactional
  void forgotPassword(String email) {
    accounts
        .byEmail(email)
        .filter(a -> a.emailVerified() && a.status().equals("ACTIVE"))
        .ifPresent(
            a -> {
              accounts.lock(a.id());
              sendAction(accounts.require(a.id()), "RESET_PASSWORD");
            });
  }

  @Transactional
  void reset(String raw, String password) {
    validatePassword(password);
    var token = consume(raw, "RESET_PASSWORD");
    db.sql(
            "UPDATE accounts SET"
                + " password_hash=:hash,account_status='ACTIVE',email_verified=1,failed_attempts=0,locked_until=NULL,updated_at=CURRENT_TIMESTAMP"
                + " WHERE id=:id")
        .param("hash", passwords.encode(password))
        .param("id", token.accountId())
        .update();
    sessions.revokeAll(token.accountId());
    db.sql(
            "UPDATE action_tokens SET consumed_at=CURRENT_TIMESTAMP WHERE account_id=:id AND"
                + " purpose='RESET_PASSWORD' AND consumed_at IS NULL")
        .param("id", token.accountId())
        .update();
    audit.record(token.accountId(), "PASSWORD_RESET", token.accountId(), "All sessions revoked");
  }

  @Transactional
  void logout(String account, String sid) {
    sessions.revoke(account, sid);
    audit.record(account, "LOGOUT", account, "Session revoked");
  }

  boolean sendAction(AccountStore.Account account, String purpose) {
    long recent =
        db.sql(
                "SELECT COUNT(*) FROM action_tokens WHERE account_id=:id AND purpose=:purpose AND"
                    + " created_at>:since")
            .param("id", account.id())
            .param("purpose", purpose)
            .param("since", Timestamp.from(Instant.now().minusSeconds(60)))
            .query(Long.class)
            .single();
    if (recent > 0) return false;
    db.sql(
            "UPDATE action_tokens SET consumed_at=CURRENT_TIMESTAMP WHERE account_id=:id AND"
                + " purpose=:purpose AND consumed_at IS NULL")
        .param("id", account.id())
        .param("purpose", purpose)
        .update();
    String raw = TokenSecrets.random();
    db.sql(
            "INSERT INTO action_tokens(id,account_id,token_hash,purpose,expires_at,created_at)"
                + " VALUES (:id,:account,:hash,:purpose,:expiry,CURRENT_TIMESTAMP)")
        .param("id", UUID.randomUUID().toString())
        .param("account", account.id())
        .param("hash", TokenSecrets.hash(raw))
        .param("purpose", purpose)
        .param("expiry", Timestamp.from(Instant.now().plus(resetTtl)))
        .update();
    String url = frontend + "/reset-password#token=" + raw;
    mail.send(
        account.email(),
        "Set your PowerConnect password",
        "Set your private password. This also ends existing sessions.\n\n"
            + url
            + "\n\n"
            + "This link expires in " + resetTtl.toMinutes()
            + " minutes and can be used once. If unexpected, contact your"
            + " Super Admin.");
    return true;
  }

  private ActionToken consume(String raw, String purpose) {
    if (raw == null || raw.length() > 128)
      throw ApiException.bad(
          "INVALID_ACTION_TOKEN", "The link is invalid, expired or already used.");
    String owner =
        db.sql("SELECT account_id FROM action_tokens WHERE token_hash=:hash AND purpose=:purpose")
            .param("hash", TokenSecrets.hash(raw))
            .param("purpose", purpose)
            .query(String.class)
            .optional()
            .orElseThrow(
                () ->
                    ApiException.bad(
                        "INVALID_ACTION_TOKEN", "The link is invalid, expired or already used."));
    accounts.lock(owner);
    var rows =
        db.sql(
                "SELECT id,account_id,expires_at,consumed_at FROM action_tokens WHERE"
                    + " token_hash=:hash AND purpose=:purpose FOR UPDATE")
            .param("hash", TokenSecrets.hash(raw))
            .param("purpose", purpose)
            .query(
                (rs, n) ->
                    new ActionToken(
                        rs.getString("id"),
                        rs.getString("account_id"),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getTimestamp("consumed_at") != null))
            .list();
    if (rows.isEmpty() || rows.get(0).consumed() || !rows.get(0).expiresAt().isAfter(Instant.now()))
      throw ApiException.bad(
          "INVALID_ACTION_TOKEN", "The link is invalid, expired or already used.");
    var token = rows.get(0);
    var account = accounts.require(token.accountId());
    if (purpose.equals("RESET_PASSWORD")
        && ((!account.status().equals("ACTIVE") && !account.status().equals("INVITED"))))
      throw ApiException.bad(
          "INVALID_ACTION_TOKEN", "The link is invalid, expired or already used.");
    db.sql("UPDATE action_tokens SET consumed_at=CURRENT_TIMESTAMP WHERE id=:id")
        .param("id", token.id())
        .update();
    return token;
  }

  static void validatePassword(String value) {
    if (value == null
        || value.length() < 12
        || value.getBytes(StandardCharsets.UTF_8).length > 72
        || value.codePoints().noneMatch(Character::isUpperCase)
        || value.codePoints().noneMatch(Character::isLowerCase)
        || value.codePoints().noneMatch(Character::isDigit))
      throw ApiException.bad(
          "PASSWORD_POLICY",
          "Use at least 12 characters, including uppercase, lowercase and a number; maximum 72"
              + " UTF-8 bytes.");
  }

  private record ActionToken(String id, String accountId, Instant expiresAt, boolean consumed) {}
}
