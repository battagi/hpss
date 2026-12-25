package com.hps.powerconnect;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
  public record Login(
      @NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 100) String password) {}

  public record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {}

  public record ResetRequest(
      @NotBlank @Size(max = 128) String token,
      @NotBlank @Size(min = 12, max = 72) String password) {}

  public record AuthResponse(String accessToken, long expiresIn, AccountStore.UserView user) {}

  private final IdentityService identity;
  private final JwtSessions sessions;
  private final AccountStore accounts;
  private final boolean secure;
  private final Duration refreshTtl;

  AuthController(
      IdentityService identity,
      JwtSessions sessions,
      AccountStore accounts,
      @Value("${apim.cookie-secure}") boolean secure,
      @Value("${apim.refresh-ttl}") Duration refreshTtl) {
    this.identity = identity;
    this.sessions = sessions;
    this.accounts = accounts;
    this.secure = secure;
    this.refreshTtl = refreshTtl;
  }

  @PostMapping("/login")
  AuthResponse login(@Valid @RequestBody Login r, HttpServletResponse response) {
    return respond(identity.login(r.email(), r.password()), response);
  }

  @PostMapping("/refresh")
  AuthResponse refresh(
      @CookieValue(name = "apim_refresh", required = false) String cookie,
      HttpServletResponse response) {
    return respond(sessions.refresh(cookie), response);
  }

  @PostMapping("/logout")
  Map<String, String> logout(@AuthenticationPrincipal Jwt jwt, HttpServletResponse response) {
    identity.logout(jwt.getSubject(), jwt.getClaimAsString("sid"));
    response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
    return Map.of("message", "Signed out.");
  }

  @GetMapping("/me")
  AccountStore.UserView me(@AuthenticationPrincipal Jwt jwt) {
    return accounts.require(jwt.getSubject()).view();
  }

  @PostMapping("/forgot-password")
  Map<String, String> forgot(@Valid @RequestBody EmailRequest r) {
    identity.forgotPassword(r.email());
    return Map.of(
        "message",
        "If an active, verified account matches this address, a reset link has been sent.");
  }

  @PostMapping("/reset-password")
  Map<String, String> reset(@Valid @RequestBody ResetRequest r) {
    identity.reset(r.token(), r.password());
    return Map.of("message", "Password changed. Sign in again with your new password.");
  }

  private AuthResponse respond(JwtSessions.Issued value, HttpServletResponse response) {
    response.addHeader(HttpHeaders.SET_COOKIE, cookie(value.refreshToken(), refreshTtl).toString());
    return new AuthResponse(value.accessToken(), value.expiresIn(), value.user());
  }

  private ResponseCookie cookie(String value, Duration maxAge) {
    return ResponseCookie.from("apim_refresh", value)
        .httpOnly(true)
        .secure(secure)
        .sameSite("Strict")
        .path("/api/auth")
        .maxAge(maxAge)
        .build();
  }
}
