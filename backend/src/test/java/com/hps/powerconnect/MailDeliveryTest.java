package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Map;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;

class MailDeliveryTest {
  @TempDir Path folder;

  @Test
  void missingSmtpCredentialsAreNamedWithoutWritingAFileOrLeakingTheMessage() throws Exception {
    @SuppressWarnings("unchecked")
    ObjectProvider<JavaMailSender> sender = mock(ObjectProvider.class);
    var mail = new MailDelivery(new MockEnvironment(), sender, "smtp", folder.toString(), "demo@demo.local");
    var failure = assertThrows(ApiException.class,
        () -> mail.send("ayoubbattagi2@gmail.com", "Setup", "secret setup link must stay private"));
    assertThat(failure.code).isEqualTo("MAIL_NOT_CONFIGURED");
    assertThat(failure.getMessage()).contains("MAIL_HOST", "MAIL_USERNAME", "MAIL_PASSWORD", "MAIL_FROM")
        .doesNotContain("secret setup link", "ayoubbattagi2@gmail.com");
    try (var files = Files.list(folder)) { assertThat(files.count()).isZero(); }
    verifyNoInteractions(sender);
  }

  @Test
  void explicitFileModeDoesNotClaimSmtpAcceptance() throws Exception {
    @SuppressWarnings("unchecked")
    ObjectProvider<JavaMailSender> sender = mock(ObjectProvider.class);
    var mail = new MailDelivery(new MockEnvironment(), sender, "file", folder.toString(), "demo@demo.local");
    mail.send("ayoubbattagi2@gmail.com", "Setup", "Local development message");
    assertThat(mail.deliveryStatus()).isEqualTo("FILE");
    try (var files = Files.list(folder)) { assertThat(files.count()).isEqualTo(1); }
    verifyNoInteractions(sender);
  }

  @Test
  void smtpAuthenticationFailureNamesGmailCredentialSettingsWithoutProviderDetails() throws Exception {
    String details = privateProviderDetails();
    var failure = sendFailure(new MailAuthenticationException(details,
        new AuthenticationFailedException(details)), details);
    assertThat(failure.code).isEqualTo("MAIL_AUTHENTICATION_FAILED");
    assertThat(failure.getMessage()).contains("MAIL_USERNAME", "MAIL_PASSWORD", "Google App Password");
  }

  @Test
  void nestedTlsFailureNamesTransportSettingsWithoutProviderDetails() throws Exception {
    String details = privateProviderDetails();
    var failure = sendFailure(new MailSendException(details,
        new MessagingException(details, new SSLHandshakeException(details))), details);
    assertThat(failure.code).isEqualTo("MAIL_TLS_FAILED");
    assertThat(failure.getMessage()).contains("MAIL_HOST", "MAIL_PORT", "MAIL_STARTTLS_REQUIRED", "MAIL_SSL_ENABLED");
  }

  @Test
  void connectionAndTimeoutFailuresInFailedMessageChainsNameNetworkSettingsSafely() throws Exception {
    String details = privateProviderDetails();
    for (var network : new Exception[] {new ConnectException(details),
        new SocketTimeoutException(details), new UnknownHostException(details)}) {
      var nested = new MessagingException(details);
      nested.setNextException(network);
      var failure = sendFailure(new MailSendException(details, null,
          Map.<Object, Exception>of("private message", nested)), details);
      assertThat(failure.code).isEqualTo("MAIL_CONNECTION_FAILED");
      assertThat(failure.getMessage()).contains("MAIL_HOST", "MAIL_PORT", "network");
    }
  }

  @Test
  void unclassifiedProviderRejectionKeepsTheSafeGenericFailure() throws Exception {
    String details = privateProviderDetails();
    var failure = sendFailure(new MailSendException(details), details);
    assertThat(failure.code).isEqualTo("MAIL_UNAVAILABLE");
  }

  private ApiException sendFailure(RuntimeException providerFailure, String privateDetails) throws Exception {
    @SuppressWarnings("unchecked")
    ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
    JavaMailSender sender = mock(JavaMailSender.class);
    when(provider.getObject()).thenReturn(sender);
    doThrow(providerFailure).when(sender).send(any(SimpleMailMessage.class));
    var env = new MockEnvironment().withProperty("spring.mail.host", "smtp.gmail.com")
        .withProperty("spring.mail.username", "unit-test-sender")
        .withProperty("spring.mail.password", TokenSecrets.random());
    var mail = new MailDelivery(env, provider, "smtp", folder.toString(), "unit-test@example.com");
    var failure = assertThrows(ApiException.class,
        () -> mail.send("ayoubbattagi2@gmail.com", "Setup", privateDetails));
    assertThat(failure.status).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    // Boolean assertions keep generated private details out of assertion-failure output too.
    assertThat(failure.getMessage().contains(privateDetails)).isFalse();
    assertThat(failure.getMessage().contains("#token=")).isFalse();
    assertThat(failure.getCause() == null).isTrue();
    try (var files = Files.list(folder)) { assertThat(files.count()).isZero(); }
    verify(sender).send(any(SimpleMailMessage.class));
    return failure;
  }

  private static String privateProviderDetails() {
    return "private provider response http://localhost:4200/reset-password#token=" + TokenSecrets.random();
  }
}
