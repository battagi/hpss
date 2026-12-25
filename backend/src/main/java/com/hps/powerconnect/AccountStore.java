package com.hps.powerconnect;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountStore {
  public record Account(
      String id,
      String email,
      String fullName,
      String passwordHash,
      String status,
      boolean emailVerified,
      String role,
      int failedAttempts,
      Instant lockedUntil,
      Instant createdAt) {
    public UserView view() {
      return new UserView(id, email, fullName, role, status, emailVerified, createdAt);
    }
  }

  public record UserView(
      String id,
      String email,
      String fullName,
      String role,
      String status,
      boolean emailVerified,
      Instant createdAt) {}

  final JdbcClient db;
  static final String SELECT =
      "SELECT a.*, r.role_name FROM accounts a JOIN account_roles r ON r.account_id=a.id ";

  AccountStore(JdbcClient db) {
    this.db = db;
  }

  Optional<Account> byEmail(String email) {
    return db.sql(SELECT + "WHERE a.email=:email")
        .param("email", normalize(email))
        .query(AccountStore::map)
        .optional();
  }

  Optional<Account> byId(String id) {
    return db.sql(SELECT + "WHERE a.id=:id").param("id", id).query(AccountStore::map).optional();
  }

  Account require(String id) {
    return byId(id)
        .orElseThrow(
            () ->
                new ApiException(
                    org.springframework.http.HttpStatus.NOT_FOUND,
                    "ACCOUNT_NOT_FOUND",
                    "Account not found."));
  }

  void lock(String id) {
    db.sql("SELECT id FROM accounts WHERE id=:id FOR UPDATE")
        .param("id", id)
        .query(String.class)
        .optional();
  }

  String insert(
      String email, String fullName, String hash, String status, boolean verified, String role) {
    String id = UUID.randomUUID().toString();
    db.sql(
            "INSERT INTO"
                + " accounts(id,email,full_name,password_hash,account_status,email_verified,created_at,updated_at)"
                + " VALUES"
                + " (:id,:email,:name,:hash,:status,:verified,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)")
        .param("id", id)
        .param("email", normalize(email))
        .param("name", fullName.trim())
        .param("hash", hash)
        .param("status", status)
        .param("verified", verified ? 1 : 0)
        .update();
    db.sql("INSERT INTO account_roles(account_id,role_name) VALUES (:id,:role)")
        .param("id", id)
        .param("role", role)
        .update();
    return id;
  }

  static Account map(ResultSet rs, int row) throws SQLException {
    var locked = rs.getTimestamp("locked_until");
    return new Account(
        rs.getString("id"),
        rs.getString("email"),
        rs.getString("full_name"),
        rs.getString("password_hash"),
        rs.getString("account_status"),
        rs.getInt("email_verified") == 1,
        rs.getString("role_name"),
        rs.getInt("failed_attempts"),
        locked == null ? null : locked.toInstant(),
        rs.getTimestamp("created_at").toInstant());
  }

  static String normalize(String email) {
    return email.trim().toLowerCase(java.util.Locale.ROOT);
  }
}
