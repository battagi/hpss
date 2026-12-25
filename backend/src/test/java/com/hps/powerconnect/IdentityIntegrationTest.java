package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class IdentityIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired AccountStore accounts;
  @Autowired PasswordEncoder passwords;
  @MockitoBean MailDelivery mail;
  static final String EMAIL = "admin@powerconnect.local", PASSWORD = "LocalDemo!2026";

  @BeforeEach
  void clear() {
    db.sql("DELETE FROM key_permissions").update();
    db.sql("DELETE FROM api_keys").update();
    db.sql("DELETE FROM action_tokens").update();
    db.sql("DELETE FROM auth_sessions").update();
    db.sql(
            "DELETE FROM account_roles WHERE account_id IN (SELECT id FROM accounts WHERE"
                + " email<>:email)")
        .param("email", EMAIL)
        .update();
    db.sql("DELETE FROM accounts WHERE email<>:email").param("email", EMAIL).update();
    db.sql("UPDATE accounts SET failed_attempts=0,locked_until=NULL WHERE email=:email")
        .param("email", EMAIL)
        .update();
    clearInvocations(mail);
  }

  String login(String email, String password) throws Exception {
    var result =
        mvc.perform(
                post("/api/auth/login")
                    .contentType("application/json")
                    .content(json.writeValueAsString(Map.of("email", email, "password", password))))
            .andExpect(status().isOk())
            .andReturn();
    return json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
  }

  String admin() {
    return accounts.insert(
        "operator@example.test", "API Admin", passwords.encode(PASSWORD), "ACTIVE", true, "ADMIN");
  }

  @Test
  void onlyTwoRolesAndNoPublicRegistration() throws Exception {
    assertThat(db.sql("SELECT role_name FROM roles").query(String.class).list())
        .containsExactlyInAnyOrder("ADMIN", "SUPER_ADMIN");
    mvc.perform(post("/api/auth/register").contentType("application/json").content("{}"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/foundation/summary")).andExpect(status().isUnauthorized());
  }

  @Test
  void superAdminInvitesAdminAndPrivateSetupActivatesIt() throws Exception {
    String token = login(EMAIL, PASSWORD);
    var response =
        mvc.perform(
                post("/api/admin/accounts")
                    .header("Authorization", "Bearer " + token)
                    .contentType("application/json")
                    .content("{\"email\":\"new@example.test\",\"fullName\":\"New Admin\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.role").value("ADMIN"))
            .andExpect(jsonPath("$.status").value("INVITED"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(response).doesNotContain("passwordHash", "token_hash");
    var captor = ArgumentCaptor.forClass(String.class);
    verify(mail).send(eq("new@example.test"), anyString(), captor.capture());
    var match = Pattern.compile("#token=([A-Za-z0-9_-]+)").matcher(captor.getValue());
    assertThat(match.find()).isTrue();
    String setup = match.group(1);
    assertThat(db.sql("SELECT token_hash FROM action_tokens").query(String.class).single())
        .isNotEqualTo(setup);
    mvc.perform(
            post("/api/auth/reset-password")
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("token", setup, "password", PASSWORD))))
        .andExpect(status().isOk());
    login("new@example.test", PASSWORD);
    mvc.perform(
            post("/api/auth/reset-password")
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("token", setup, "password", PASSWORD))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void adminCannotManageAccountsButCanManageApis() throws Exception {
    admin();
    String token = login("operator@example.test", PASSWORD);
    mvc.perform(get("/api/admin/accounts").header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/admin/accounts")
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/catalog").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
    mvc.perform(get("/api/keys").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
  }

  @Test
  void superAdminUpdatesDisablesAndDeletesAdmin() throws Exception {
    String id = admin(),
        superToken = login(EMAIL, PASSWORD),
        adminToken = login("operator@example.test", PASSWORD);
    mvc.perform(
            patch("/api/admin/accounts/" + id)
                .header("Authorization", "Bearer " + superToken)
                .contentType("application/json")
                .content("{\"fullName\":\"Updated Admin\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.fullName").value("Updated Admin"));
    mvc.perform(
            post("/api/admin/accounts/" + id + "/disable")
                .header("Authorization", "Bearer " + superToken))
        .andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isUnauthorized());
    mvc.perform(delete("/api/admin/accounts/" + id).header("Authorization", "Bearer " + superToken))
        .andExpect(status().isNoContent());
    assertThat(accounts.byId(id)).isEmpty();
  }

  @Test
  void deletingAdminRevokesOwnedKeysAndRetainsHistory() throws Exception {
    String id = admin(), superToken = login(EMAIL, PASSWORD);
    String keyId = java.util.UUID.randomUUID().toString();
    db.sql(
            "INSERT INTO"
                + " api_keys(id,owner_id,key_label,key_hash,key_prefix,expires_at,created_at,application_name)"
                + " VALUES (:id,:owner,'Delete"
                + " test',:hash,'pc_prefix',:expiry,CURRENT_TIMESTAMP,'Test client')")
        .param("id", keyId)
        .param("owner", id)
        .param("hash", TokenSecrets.hash(TokenSecrets.random()))
        .param("expiry", java.sql.Timestamp.from(Instant.now().plusSeconds(3600)))
        .update();
    mvc.perform(delete("/api/admin/accounts/" + id).header("Authorization", "Bearer " + superToken))
        .andExpect(status().isNoContent());
    assertThat(accounts.byId(id)).isEmpty();
    assertThat(
            db.sql("SELECT owner_id FROM api_keys WHERE id=:id")
                .param("id", keyId)
                .query(String.class)
                .single())
        .isEqualTo(accounts.byEmail(EMAIL).orElseThrow().id());
    assertThat(
            db.sql("SELECT revoked_at FROM api_keys WHERE id=:id")
                .param("id", keyId)
                .query(java.sql.Timestamp.class)
                .single())
        .isNotNull();
  }

  @Test
  void superAdminAccountIsProtected() throws Exception {
    String token = login(EMAIL, PASSWORD), id = accounts.byEmail(EMAIL).orElseThrow().id();
    mvc.perform(delete("/api/admin/accounts/" + id).header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden());
    mvc.perform(
            patch("/api/admin/accounts/" + id + "/role")
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content("{\"role\":\"SUPER_ADMIN\"}"))
        .andExpect(status().isNotFound());
  }

  @Test
  void logoutRevokesSessionAndSecretsStayOutOfResponses() throws Exception {
    String token = login(EMAIL, PASSWORD);
    String response =
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(response).doesNotContain("password", "hash", "refreshToken");
    mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void refreshRotatesAndReplayRevokesSession() throws Exception {
    var r =
        mvc.perform(
                post("/api/auth/login")
                    .contentType("application/json")
                    .content(json.writeValueAsString(Map.of("email", EMAIL, "password", PASSWORD))))
            .andExpect(status().isOk())
            .andReturn();
    String cookie =
        r.getResponse()
            .getHeader("Set-Cookie")
            .split(";", 2)[0]
            .substring("apim_refresh=".length());
    var refreshed =
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("apim_refresh", cookie)))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(refreshed.getResponse().getHeader("Set-Cookie"))
        .contains("HttpOnly", "SameSite=Strict");
    mvc.perform(post("/api/auth/refresh").cookie(new Cookie("apim_refresh", cookie)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void wrongPasswordsLockAccountAndOriginIsChecked() throws Exception {
    for (int i = 0; i < 5; i++)
      mvc.perform(
              post("/api/auth/login")
                  .contentType("application/json")
                  .content(
                      json.writeValueAsString(
                          Map.of("email", EMAIL, "password", "WrongPassword!2026"))))
          .andExpect(status().isUnauthorized());
    assertThat(accounts.byEmail(EMAIL).orElseThrow().lockedUntil()).isAfter(Instant.now());
    mvc.perform(
            post("/api/auth/login")
                .header("Origin", "https://untrusted.example")
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isForbidden());
  }
}
