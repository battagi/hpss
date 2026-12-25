package com.hps.powerconnect;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(0)
public class BootstrapData implements ApplicationRunner {
  private final AccountStore accounts;
  private final PasswordEncoder passwords;
  private final AuditTrail audit;
  private final JdbcClient db;
  private final Environment env;
  private final String email, password;

  @Value("${APIM_DEMO_UPSTREAM_URL:http://localhost:9099/echo}")
  private String demoUpstream;

  BootstrapData(
      AccountStore accounts,
      PasswordEncoder passwords,
      AuditTrail audit,
      JdbcClient db,
      Environment env,
      @Value("${apim.bootstrap-email}") String email,
      @Value("${apim.bootstrap-password}") String password) {
    this.accounts = accounts;
    this.passwords = passwords;
    this.audit = audit;
    this.db = db;
    this.env = env;
    this.email = email;
    this.password = password;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    long administrators =
        db.sql(
                "SELECT COUNT(*) FROM accounts a JOIN account_roles r ON r.account_id=a.id WHERE"
                    + " r.role_name='SUPER_ADMIN' AND a.account_status='ACTIVE'")
            .query(Long.class)
            .single();
    if (administrators == 0) {
      if (email.isBlank() || password.isBlank())
        throw new IllegalStateException(
            "Provide APIM_ADMIN_EMAIL and APIM_ADMIN_PASSWORD for the first startup.");
      IdentityService.validatePassword(password);
      String id =
          accounts.insert(
              email, "Ayoub Battagi", passwords.encode(password), "ACTIVE", true, "SUPER_ADMIN");
      audit.record(null, "ADMIN_BOOTSTRAPPED", id, "Initial administrator created");
    }
    if (env.acceptsProfiles(Profiles.of("dev", "test"))
        && db.sql("SELECT COUNT(*) FROM api_catalog").query(Long.class).single() == 0) {
      db.sql(
              "INSERT INTO api_catalog(id,api_name,description,enabled,created_at) VALUES"
                  + " ('00000000-0000-0000-0000-000000000001','Sandbox Echo','Fictional seed record"
                  + " for database read demonstration; no HPS service"
                  + " connection.',1,CURRENT_TIMESTAMP)")
          .update();
      db.sql(
              "INSERT INTO api_versions(id,api_id,version_label,upstream_url,enabled) VALUES"
                  + " ('00000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-000000000001','v1',:upstream,1)")
          .param("upstream", demoUpstream)
          .update();
    }
  }
}
