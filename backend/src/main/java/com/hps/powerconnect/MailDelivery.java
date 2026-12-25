package com.hps.powerconnect;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.UUID;
import javax.net.ssl.SSLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
public class MailDelivery {
  private static final Logger log = LoggerFactory.getLogger(MailDelivery.class);
  private final String delivery;
  private final Environment env;
  private final Path folder;
  private final ObjectProvider<JavaMailSender> sender;
  private final String from;

  MailDelivery(
      Environment env,
      ObjectProvider<JavaMailSender> sender,
      @Value("${apim.mail-delivery:smtp}") String delivery,
      @Value("${apim.dev-mail-dir:./data/mail}") String folder,
      @Value("${apim.mail-from}") String from) {
    this.delivery = delivery.trim().toLowerCase(Locale.ROOT);
    if (!this.delivery.equals("file") && !this.delivery.equals("smtp"))
      throw new IllegalArgumentException("APIM_MAIL_DELIVERY must be file or smtp.");
    this.env = env;
    this.folder = Path.of(folder);
    this.sender = sender;
    this.from = from;
  }

  void send(String to, String subject, String body) {
    // Selecting SMTP never falls back to a local file, even under the dev profile.
    if (delivery.equals("smtp")) requireSmtpConfiguration();
    try {
      if (delivery.equals("file")) {
        Files.createDirectories(folder);
        String content =
            "From: "
                + from
                + "\nTo: "
                + to
                + "\nSubject: "
                + subject
                + "\nDate: "
                + Instant.now()
                + "\nContent-Type: text/plain; charset=UTF-8\n\n"
                + body
                + "\n";
        Path output = folder.resolve(System.currentTimeMillis() + "-" + UUID.randomUUID() + ".eml");
        Files.writeString(output, content);
        try {
          Files.setPosixFilePermissions(
              output, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
          /* Windows ACLs are configured by the operator. */
        }
      } else {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        sender.getObject().send(message);
        log.info("SMTP provider accepted a PowerConnect account email.");
      }
    } catch (Exception e) {
      // Provider exceptions can contain recipient addresses or message content; never echo them.
      throw sanitizedFailure(e);
    }
  }

  private ApiException sanitizedFailure(Exception failure) {
    boolean authentication = false, tls = false, connection = false;
    var pending = new ArrayDeque<Throwable>();
    var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
    pending.add(failure);
    while (!pending.isEmpty()) {
      var current = pending.removeFirst();
      if (!seen.add(current)) continue;
      authentication |= current instanceof MailAuthenticationException
          || current instanceof AuthenticationFailedException;
      tls |= current instanceof SSLException;
      connection |= current instanceof SocketException
          || current instanceof SocketTimeoutException
          || current instanceof UnknownHostException;
      if (current.getCause() != null) pending.add(current.getCause());
      if (current instanceof MessagingException messaging && messaging.getNextException() != null)
        pending.add(messaging.getNextException());
      if (current instanceof MailSendException sending)
        for (var failed : sending.getFailedMessages().values())
          if (failed != null) pending.add(failed);
    }
    // Inspect exception types only; never return provider messages or retain their causes.
    if (authentication)
      return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_AUTHENTICATION_FAILED",
          "SMTP authentication failed. Check MAIL_USERNAME and MAIL_PASSWORD; Gmail requires a Google App Password.");
    if (tls)
      return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_TLS_FAILED",
          "SMTP TLS negotiation failed. Check MAIL_HOST, MAIL_PORT, MAIL_STARTTLS_ENABLED, MAIL_STARTTLS_REQUIRED and MAIL_SSL_ENABLED.");
    if (connection)
      return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_CONNECTION_FAILED",
          "SMTP connection failed or timed out. Check MAIL_HOST, MAIL_PORT and network access.");
    return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_UNAVAILABLE",
        "The email service is unavailable. Please try again later.");
  }

  String deliveryStatus() {
    return delivery.equals("file") ? "FILE" : "SMTP_ACCEPTED";
  }

  private void requireSmtpConfiguration() {
    var missing = new ArrayList<String>();
    if (env.getProperty("spring.mail.host", "").isBlank()) missing.add("MAIL_HOST");
    if (env.getProperty("spring.mail.properties.mail.smtp.auth", Boolean.class, true)) {
      if (env.getProperty("spring.mail.username", "").isBlank()) missing.add("MAIL_USERNAME");
      if (env.getProperty("spring.mail.password", "").isBlank()) missing.add("MAIL_PASSWORD");
    }
    if (from.isBlank() || from.endsWith(".test") || from.endsWith(".example")
        || from.endsWith(".local")) missing.add("MAIL_FROM");
    if (!missing.isEmpty())
      throw new ApiException(
          org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
          "MAIL_NOT_CONFIGURED",
          "Configure " + String.join(", ", missing) + " locally before sending email.");
  }
}
