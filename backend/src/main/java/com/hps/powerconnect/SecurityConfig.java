package com.hps.powerconnect;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  SecretKey signingKey(
      Environment env,
      @Value("${apim.jwt-secret}") String configured,
      @Value("${apim.dev-key-file:./data/dev-jwt.key}") String devFile)
      throws java.io.IOException {
    String key = configured;
    if (key.isBlank()) {
      if (!env.acceptsProfiles(Profiles.of("dev", "test")))
        throw new IllegalStateException("APIM_JWT_SECRET is required outside dev/test.");
      Path path = Path.of(devFile);
      Files.createDirectories(path.toAbsolutePath().getParent());
      if (!Files.exists(path)) {
        Files.writeString(path, TokenSecrets.random());
        try {
          Files.setPosixFilePermissions(
              path, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
        }
      }
      key = Files.readString(path).trim();
    }
    if (key.getBytes(StandardCharsets.UTF_8).length < 32)
      throw new IllegalStateException("APIM_JWT_SECRET must contain at least 32 UTF-8 bytes.");
    return new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtEncoder jwtEncoder(SecretKey key) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(key));
  }

  @Bean
  JwtDecoder jwtDecoder(
      SecretKey key,
      ObjectProvider<JwtSessions> sessions,
      @Value("${apim.issuer}") String issuer,
      @Value("${apim.audience}") String audience) {
    var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    var failure = new OAuth2Error("invalid_token", "Invalid or revoked session", null);
    OAuth2TokenValidator<Jwt> required =
        jwt ->
            jwt.getExpiresAt() != null
                    && jwt.getIssuedAt() != null
                    && jwt.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(failure);
    OAuth2TokenValidator<Jwt> session =
        jwt ->
            sessions.getObject().live(jwt)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(failure);
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            new JwtTimestampValidator(Duration.ZERO),
            new JwtIssuerValidator(issuer),
            required,
            session));
    return decoder;
  }

  @Bean
  SecurityFilterChain security(
      HttpSecurity http,
      JwtDecoder decoder,
      AccountStore accounts,
      ObjectMapper json,
      @Value("${apim.frontend-url}") String frontend)
      throws Exception {
    String origin =
        java.net.URI.create(frontend).getScheme()
            + "://"
            + java.net.URI.create(frontend).getRawAuthority();
    var cors = new CorsConfiguration();
    cors.setAllowedOrigins(List.of(origin));
    cors.setAllowCredentials(true);
    cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    cors.setAllowedHeaders(List.of("Authorization", "Content-Type"));
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", cors);
    // Bearer requests are not cookie-authenticated. Refresh is protected by a strict origin check
    // and SameSite=Strict.
    http.csrf(c -> c.disable())
        .cors(c -> c.configurationSource(source))
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    http.authorizeHttpRequests(
        a ->
            a.requestMatchers(HttpMethod.OPTIONS, "/**")
                .permitAll()
                .requestMatchers("/actuator/health", "/api/health")
                .permitAll()
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/auth/login",
                    "/api/auth/forgot-password",
                    "/api/auth/reset-password",
                    "/api/auth/refresh")
                .permitAll()
                .requestMatchers("/gateway/**")
                .permitAll()
                .requestMatchers("/api/admin/**")
                .hasRole("SUPER_ADMIN")
                .requestMatchers("/api/**")
                .hasAnyRole("ADMIN", "SUPER_ADMIN")
                .anyRequest()
                .authenticated());
    http.oauth2ResourceServer(
        o ->
            o.jwt(
                    j ->
                        j.decoder(decoder)
                            .jwtAuthenticationConverter(
                                jwt -> {
                                  var user = accounts.require(jwt.getSubject());
                                  return new JwtAuthenticationToken(
                                      jwt,
                                      List.of(new SimpleGrantedAuthority("ROLE_" + user.role())),
                                      user.id());
                                }))
                .authenticationEntryPoint(
                    (req, res, e) -> {
                      res.setStatus(401);
                      res.setContentType("application/json");
                      res.setHeader("Cache-Control", "no-store");
                      json.writeValue(
                          res.getOutputStream(),
                          ApiErrors.body("UNAUTHENTICATED", "Please sign in again."));
                    }));
    http.exceptionHandling(
        e ->
            e.accessDeniedHandler(
                (req, res, ex) -> {
                  res.setStatus(403);
                  res.setContentType("application/json");
                  json.writeValue(
                      res.getOutputStream(),
                      ApiErrors.body("FORBIDDEN", "You do not have permission for this action."));
                }));
    http.headers(h -> h.frameOptions(f -> f.deny()).contentTypeOptions(c -> {}));
    http.addFilterBefore(
        new OncePerRequestFilter() {
          @Override
          protected void doFilterInternal(
              jakarta.servlet.http.HttpServletRequest request,
              jakarta.servlet.http.HttpServletResponse response,
              jakarta.servlet.FilterChain chain)
              throws jakarta.servlet.ServletException, java.io.IOException {
            String supplied = request.getHeader("Origin");
            if (!request.getMethod().equals("GET")
                && !request.getMethod().equals("OPTIONS")
                && supplied != null
                && !origin.equals(supplied)) {
              response.setStatus(403);
              response.setContentType("application/json");
              json.writeValue(
                  response.getOutputStream(),
                  ApiErrors.body("UNTRUSTED_ORIGIN", "Request origin is not permitted."));
              return;
            }
            if (request.getRequestURI().startsWith("/api/auth"))
              response.setHeader("Cache-Control", "no-store");
            chain.doFilter(request, response);
          }
        },
        UsernamePasswordAuthenticationFilter.class);
    return http.build();
  }
}
