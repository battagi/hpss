package com.hps.powerconnect;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/accounts")
public class AdminController {
  public record CreateAdmin(
      @NotBlank @Email @Size(max = 254) String email,
      @NotBlank @Size(min = 2, max = 100) String fullName) {}

  public record UpdateAdmin(@NotBlank @Size(min = 2, max = 100) String fullName) {}

  private final AccountAdministration service;
  private final MailDelivery mail;

  AdminController(AccountAdministration service, MailDelivery mail) {
    this.service = service;
    this.mail = mail;
  }

  @GetMapping
  AccountAdministration.Page<AccountStore.UserView> list(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "") String status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return service.list(q, status, page, size);
  }

  @PostMapping
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  AccountStore.UserView create(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateAdmin request,
      HttpServletResponse response) {
    var account = service.create(jwt.getSubject(), request.email(), request.fullName());
    response.setHeader("X-APIM-Mail-Delivery", mail.deliveryStatus());
    return account;
  }

  @PatchMapping("/{id}")
  AccountStore.UserView update(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable String id,
      @Valid @RequestBody UpdateAdmin request) {
    return service.update(jwt.getSubject(), id, request.fullName());
  }

  @PostMapping("/{id}/{action:disable|reactivate|invite}")
  AccountStore.UserView transition(
      @AuthenticationPrincipal Jwt jwt, @PathVariable String id, @PathVariable String action,
      HttpServletResponse response) {
    var account = service.transition(jwt.getSubject(), id, action);
    if (action.equals("invite"))
      response.setHeader("X-APIM-Mail-Delivery", mail.deliveryStatus());
    return account;
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
  void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    service.delete(jwt.getSubject(), id);
  }
}
