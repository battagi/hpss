package com.hps.powerconnect;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Super Admin provisions Admins. No endpoint promotes an Admin to Super Admin. */
@Service
public class AccountAdministration {
  public record Page<T>(List<T> items, long total, int page, int size) {}

  private final JdbcClient db;
  private final AccountStore accounts;
  private final JwtSessions sessions;
  private final AuditTrail audit;
  private final PasswordEncoder passwords;
  private final IdentityService identity;

  AccountAdministration(
      JdbcClient db,
      AccountStore accounts,
      JwtSessions sessions,
      AuditTrail audit,
      PasswordEncoder passwords,
      IdentityService identity) {
    this.db = db;
    this.accounts = accounts;
    this.sessions = sessions;
    this.audit = audit;
    this.passwords = passwords;
    this.identity = identity;
  }

  Page<AccountStore.UserView> list(String query, String status, int page, int size) {
    if (page < 0 || page > 100000 || query.length() > 100) {
      throw ApiException.bad("INVALID_QUERY", "Invalid search or page.");
    }
    size = Math.max(1, Math.min(size, 100));
    String filter =
        " WHERE r.role_name='ADMIN' AND (:empty=1 OR a.account_status=:status) AND (LOWER(a.email)"
            + " LIKE :q OR LOWER(a.full_name) LIKE :q)";
    String q = "%" + query.toLowerCase(java.util.Locale.ROOT).trim() + "%";
    String from = " FROM accounts a JOIN account_roles r ON r.account_id=a.id";
    long total =
        db.sql("SELECT COUNT(*)" + from + filter)
            .param("empty", status.isBlank() ? 1 : 0)
            .param("status", status)
            .param("q", q)
            .query(Long.class)
            .single();
    var items =
        db
            .sql(
                AccountStore.SELECT
                    + filter
                    + " ORDER BY a.created_at DESC,a.id OFFSET :offset ROWS FETCH NEXT :size ROWS"
                    + " ONLY")
            .param("empty", status.isBlank() ? 1 : 0)
            .param("status", status)
            .param("q", q)
            .param("offset", page * size)
            .param("size", size)
            .query(AccountStore::map)
            .list()
            .stream()
            .map(AccountStore.Account::view)
            .toList();
    return new Page<>(items, total, page, size);
  }

  @Transactional
  AccountStore.UserView create(String actor, String email, String name) {
    requireSuper(actor);
    if (accounts.byEmail(email).isPresent())
      throw ApiException.bad("EMAIL_EXISTS", "This email is already in use.");
    String id =
        accounts.insert(
            email, name, passwords.encode(TokenSecrets.random()), "INVITED", false, "ADMIN");
    identity.sendAction(accounts.require(id), "RESET_PASSWORD");
    audit.record(actor, "ADMIN_CREATED", id, "Private password setup invitation generated");
    return accounts.require(id).view();
  }

  @Transactional
  AccountStore.UserView update(String actor, String target, String name) {
    requireAdminTarget(actor, target);
    db.sql("UPDATE accounts SET full_name=:name,updated_at=CURRENT_TIMESTAMP WHERE id=:id")
        .param("name", name.trim())
        .param("id", target)
        .update();
    audit.record(actor, "ADMIN_UPDATED", target, "Display name updated");
    return accounts.require(target).view();
  }

  @Transactional
  AccountStore.UserView transition(String actor, String target, String action) {
    var account = requireAdminTarget(actor, target);
    if (action.equals("invite")) {
      if (!account.status().equals("INVITED"))
        throw ApiException.bad("INVALID_STATE", "Only invited accounts can receive setup links.");
      if (!identity.sendAction(account, "RESET_PASSWORD"))
        throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "SETUP_EMAIL_RATE_LIMITED",
            "Wait one minute before resending the setup email.");
    } else {
      String next =
          switch (action) {
            case "disable" -> "DISABLED";
            case "reactivate" -> "ACTIVE";
            default -> throw ApiException.bad("INVALID_ACTION", "Unknown action.");
          };
      if (next.equals("ACTIVE") && !account.emailVerified())
        throw ApiException.bad("SETUP_REQUIRED", "Admin must set a password first.");
      db.sql("UPDATE accounts SET account_status=:status,updated_at=CURRENT_TIMESTAMP WHERE id=:id")
          .param("status", next)
          .param("id", target)
          .update();
      sessions.revokeAll(target);
      db.sql(
              "UPDATE action_tokens SET consumed_at=CURRENT_TIMESTAMP WHERE account_id=:id AND"
                  + " consumed_at IS NULL")
          .param("id", target)
          .update();
    }
    audit.record(
        actor,
        "ADMIN_" + action.toUpperCase(java.util.Locale.ROOT),
        target,
        "Admin access updated");
    return accounts.require(target).view();
  }

  @Transactional
  void delete(String actor, String target) {
    requireAdminTarget(actor, target);
    db.sql(
            "UPDATE api_keys SET owner_id=:actor,revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP)"
                + " WHERE owner_id=:target")
        .param("actor", actor)
        .param("target", target)
        .update();
    db.sql("DELETE FROM auth_sessions WHERE account_id=:id").param("id", target).update();
    db.sql("DELETE FROM action_tokens WHERE account_id=:id").param("id", target).update();
    db.sql("DELETE FROM account_roles WHERE account_id=:id").param("id", target).update();
    db.sql("DELETE FROM accounts WHERE id=:id").param("id", target).update();
    audit.record(
        actor,
        "ADMIN_DELETED",
        target,
        "Admin deleted; owned API keys revoked and reassigned; audit retained");
  }

  private AccountStore.Account requireAdminTarget(String actor, String target) {
    requireSuper(actor);
    accounts.lock(target);
    var account = accounts.require(target);
    if (!account.role().equals("ADMIN"))
      throw new ApiException(
          HttpStatus.FORBIDDEN, "PROTECTED_ACCOUNT", "Only Admin accounts can be managed here.");
    return account;
  }

  private void requireSuper(String actor) {
    var account = accounts.require(actor);
    if (!account.role().equals("SUPER_ADMIN") || !account.status().equals("ACTIVE"))
      throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Super Admin permission required.");
  }
}
