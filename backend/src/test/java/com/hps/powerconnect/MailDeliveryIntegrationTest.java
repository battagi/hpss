package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Full provisioning path, using a local SMTP protocol server. No external email is sent. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:apim-mail-test;DB_CLOSE_DELAY=-1;MODE=Oracle",
    "apim.mail-delivery=smtp", "apim.mail-from=powerconnect@example.com",
    "apim.frontend-url=http://localhost:4200", "apim.reset-ttl=PT30M",
    "spring.mail.host=127.0.0.1", "spring.mail.username=", "spring.mail.password=",
    "spring.mail.properties.mail.smtp.auth=false",
    "spring.mail.properties.mail.smtp.starttls.enable=false",
    "spring.mail.properties.mail.smtp.starttls.required=false",
    "spring.mail.properties.mail.smtp.ssl.enable=false", "spring.mail.properties.mail.debug=false"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles({"dev", "test"})
class MailDeliveryIntegrationTest {
  private static final String RECIPIENT = "ayoubbattagi2@gmail.com";
  private static final String PASSWORD = "LocalDemo!2026";
  private static final SmtpCapture SMTP = new SmtpCapture();
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired AccountStore accounts;

  @DynamicPropertySource
  static void smtpProperties(DynamicPropertyRegistry properties) {
    properties.add("spring.mail.port", () -> SMTP.port());
  }

  @BeforeEach
  void clear() {
    SMTP.reject = false;
    SMTP.messages.clear();
    accounts.byEmail(RECIPIENT).ifPresent(account -> {
      db.sql("DELETE FROM action_tokens WHERE account_id=:id").param("id", account.id()).update();
      db.sql("DELETE FROM auth_sessions WHERE account_id=:id").param("id", account.id()).update();
      db.sql("DELETE FROM account_roles WHERE account_id=:id").param("id", account.id()).update();
      db.sql("DELETE FROM accounts WHERE id=:id").param("id", account.id()).update();
    });
  }

  @AfterAll
  static void closeSmtp() throws IOException {
    SMTP.close();
  }

  @Test
  void devProfileUsesSmtpAndSetupLinkIsSingleUseAndExpiresAfterThirtyMinutes() throws Exception {
    String adminJwt = login();
    var created = create(adminJwt);
    assertStatus(created, 201);
    assertThat(created.getResponse().getHeader("X-APIM-Mail-Delivery")).isEqualTo("SMTP_ACCEPTED");
    String raw = receivedToken();
    String accountId = accounts.byEmail(RECIPIENT).orElseThrow().id();
    var timing = db.sql("SELECT created_at,expires_at FROM action_tokens WHERE account_id=:id")
        .param("id", accountId).query((rs, row) -> Duration.between(
            rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant()).toSeconds())
        .single();
    assertThat(timing).isBetween(1798L, 1801L);
    assertThat(db.sql("SELECT token_hash FROM action_tokens WHERE account_id=:id")
        .param("id", accountId).query(String.class).single().equals(raw)).isFalse();
    assertStatus(reset(raw), 200);
    assertThat(accounts.byEmail(RECIPIENT).orElseThrow().status()).isEqualTo("ACTIVE");
    assertStatus(reset(raw), 400);
  }

  @Test
  void resendPreservesAccountInvalidatesOldLinkAndRejectsExpiredReplacement() throws Exception {
    String adminJwt = login();
    assertStatus(create(adminJwt), 201);
    String oldToken = receivedToken();
    var before = accounts.byEmail(RECIPIENT).orElseThrow();
    assertStatus(invite(adminJwt, before.id()), 429);
    ageInvitation(before.id());
    var resent = invite(adminJwt, before.id());
    assertStatus(resent, 200);
    assertThat(resent.getResponse().getHeader("X-APIM-Mail-Delivery")).isEqualTo("SMTP_ACCEPTED");
    String replacement = receivedToken();
    var after = accounts.byEmail(RECIPIENT).orElseThrow();
    assertThat(after.id()).isEqualTo(before.id());
    assertThat(after.passwordHash().equals(before.passwordHash())).isTrue();
    assertThat(replacement.equals(oldToken)).isFalse();
    assertStatus(reset(oldToken), 400);
    db.sql("UPDATE action_tokens SET expires_at=:expiry WHERE token_hash=:hash")
        .param("expiry", Timestamp.from(Instant.now().minusSeconds(1)))
        .param("hash", TokenSecrets.hash(replacement)).update();
    assertStatus(reset(replacement), 400);
    assertThat(accounts.byEmail(RECIPIENT).orElseThrow().status()).isEqualTo("INVITED");
  }

  @Test
  void rejectedSmtpRollsBackCreationAndPreservesExistingInvitationOnResendFailure() throws Exception {
    String adminJwt = login();
    SMTP.reject = true;
    var rejected = create(adminJwt);
    assertStatus(rejected, 503);
    assertThat(json.readTree(rejected.getResponse().getContentAsString()).get("code").asText())
        .isEqualTo("MAIL_UNAVAILABLE");
    assertThat(accounts.byEmail(RECIPIENT)).isEmpty();
    SMTP.reject = false;
    assertStatus(create(adminJwt), 201);
    String original = receivedToken();
    String id = accounts.byEmail(RECIPIENT).orElseThrow().id();
    ageInvitation(id);
    SMTP.reject = true;
    var resend = invite(adminJwt, id);
    assertStatus(resend, 503);
    assertThat(resend.getResponse().getContentAsString().contains(original)).isFalse();
    assertThat(resend.getResponse().getContentAsString().contains("#token=")).isFalse();
    assertThat(db.sql("SELECT COUNT(*) FROM action_tokens WHERE account_id=:id AND consumed_at IS NULL")
        .param("id", id).query(Long.class).single()).isEqualTo(1);
    assertStatus(reset(original), 200);
  }

  private String login() throws Exception {
    var result = mvc.perform(post("/api/auth/login").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", "admin@powerconnect.local", "password", PASSWORD))))
        .andReturn();
    assertStatus(result, 200);
    return json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
  }

  private MvcResult create(String jwt) throws Exception {
    return mvc.perform(post("/api/admin/accounts").header("Authorization", "Bearer " + jwt)
        .contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", RECIPIENT, "fullName", "SMTP Test Admin"))))
        .andReturn();
  }

  private MvcResult invite(String jwt, String id) throws Exception {
    return mvc.perform(post("/api/admin/accounts/" + id + "/invite")
        .header("Authorization", "Bearer " + jwt)).andReturn();
  }

  private MvcResult reset(String token) throws Exception {
    return mvc.perform(post("/api/auth/reset-password").contentType("application/json")
        .content(json.writeValueAsString(Map.of("token", token, "password", PASSWORD)))).andReturn();
  }

  private void ageInvitation(String id) {
    db.sql("UPDATE action_tokens SET created_at=:created WHERE account_id=:id")
        .param("created", Timestamp.from(Instant.now().minusSeconds(61))).param("id", id).update();
  }

  private static void assertStatus(MvcResult result, int expected) {
    // Never dump request bodies, authorization headers or setup links on assertion failure.
    assertThat(result.getResponse().getStatus()).as("HTTP status").isEqualTo(expected);
  }

  private String receivedToken() throws Exception {
    String message = SMTP.messages.poll(3, TimeUnit.SECONDS);
    assertThat(message != null).as("local SMTP server accepted a setup message").isTrue();
    var mime = new MimeMessage(Session.getInstance(new Properties()),
        new ByteArrayInputStream(message.getBytes(StandardCharsets.UTF_8)));
    assertThat(mime.getAllRecipients().length).isEqualTo(1);
    assertThat(mime.getAllRecipients()[0].toString()).isEqualTo(RECIPIENT);
    var matcher = Pattern.compile("https?://[^\\s]+/reset-password#token=([A-Za-z0-9_-]+)")
        .matcher(mime.getContent().toString());
    assertThat(matcher.find()).as("setup link is present").isTrue();
    var uri = URI.create(matcher.group());
    assertThat(uri.getHost()).isEqualTo("localhost");
    assertThat(uri.getPort()).isEqualTo(4200);
    assertThat(uri.getPath()).isEqualTo("/reset-password");
    return matcher.group(1);
  }

  private static final class SmtpCapture implements AutoCloseable {
    final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
    final ServerSocket socket;
    final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
      var thread = new Thread(runnable, "local-smtp-test");
      thread.setDaemon(true);
      return thread;
    });
    volatile boolean reject;

    SmtpCapture() {
      try { socket = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")); }
      catch (IOException exception) { throw new IllegalStateException("Cannot start local SMTP test server"); }
      worker.submit(() -> {
        while (!socket.isClosed()) {
          try (var connection = socket.accept()) { handle(connection); }
          catch (IOException ignored) { /* Closing the local server ends the worker. */ }
        }
      });
    }

    int port() { return socket.getLocalPort(); }

    void handle(Socket connection) throws IOException {
      connection.setSoTimeout(5000);
      var input = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
      var output = new BufferedWriter(new OutputStreamWriter(connection.getOutputStream(), StandardCharsets.UTF_8));
      reply(output, "220 localhost ESMTP");
      String line;
      while ((line = input.readLine()) != null) {
        if (line.startsWith("EHLO") || line.startsWith("HELO")) reply(output, "250 localhost");
        else if (line.startsWith("MAIL FROM:") || line.startsWith("RCPT TO:") || line.equals("RSET")) reply(output, "250 OK");
        else if (line.equals("DATA")) {
          reply(output, "354 End with dot");
          var content = new StringBuilder();
          while ((line = input.readLine()) != null && !line.equals(".")) content.append(line).append("\r\n");
          if (reject) reply(output, "550 Test rejection");
          else { messages.add(content.toString()); reply(output, "250 Accepted"); }
        } else if (line.equals("QUIT")) { reply(output, "221 Bye"); return; }
        else reply(output, "250 OK");
      }
    }

    void reply(BufferedWriter output, String response) throws IOException {
      output.write(response + "\r\n");
      output.flush();
    }

    public void close() throws IOException { socket.close(); worker.shutdownNow(); }
  }
}
