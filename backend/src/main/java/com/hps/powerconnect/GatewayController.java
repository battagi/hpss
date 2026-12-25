package com.hps.powerconnect;

import jakarta.servlet.http.HttpServletRequest;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
public class GatewayController {
  private static final int MAX_BYTES = 4 * 1024 * 1024;
  private static final Set<String> HOP_HEADERS =
      Set.of(
          "connection",
          "keep-alive",
          "proxy-authenticate",
          "proxy-authorization",
          "te",
          "trailer",
          "transfer-encoding",
          "upgrade",
          "host",
          "content-length",
          "authorization",
          "cookie",
          "set-cookie",
          "x-api-key",
          "expect",
          "forwarded",
          "x-forwarded-for",
          "x-forwarded-host",
          "x-forwarded-proto");
  private static final Set<String> METHODS =
      Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
  private final HttpClient client =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(3))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
  private final CatalogService catalog;
  private final ApiKeyService keys;
  private final RequestEventService events;
  private final JdbcClient db;
  private final UpstreamCredentials upstreamCredentials;

  private final RatePolicies policies;

  GatewayController(
      CatalogService catalog,
      ApiKeyService keys,
      RequestEventService events,
      JdbcClient db,
      RatePolicies policies,
      UpstreamCredentials upstreamCredentials) {
    this.catalog = catalog;
    this.keys = keys;
    this.events = events;
    this.db = db;
    this.policies = policies;
    this.upstreamCredentials = upstreamCredentials;
  }

  @RequestMapping("/gateway/{version}/**")
  ResponseEntity<byte[]> forward(@PathVariable String version, HttpServletRequest incoming)
      throws Exception {
    long start = System.nanoTime();
    String caller = null, eventVersion = null, reason = null;
    int status = 500;
    try {
      var route = catalog.version(version);
      eventVersion = route.id();
      if (!METHODS.contains(incoming.getMethod()))
        throw new ApiException(
            HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "Unsupported HTTP method.");
      boolean enabled =
          db.sql("SELECT enabled FROM api_catalog WHERE id=:id")
                  .param("id", route.apiId())
                  .query(Integer.class)
                  .single()
              == 1;
      if (!enabled || !route.enabled())
        throw new ApiException(
            HttpStatus.SERVICE_UNAVAILABLE, "API_DISABLED", "This API is disabled.");
      caller = keys.authenticate(incoming.getHeader("X-API-Key"), version);
      catalog.validateOrigin(route.upstreamUrl());
      String prefix = "/gateway/" + version;
      String suffix = incoming.getRequestURI().substring(prefix.length());
      String decoded = java.net.URLDecoder.decode(suffix, java.nio.charset.StandardCharsets.UTF_8);
      if (decoded.contains("..") || decoded.contains("\\") || decoded.contains("\u0000"))
        throw ApiException.bad("INVALID_PATH", "Invalid gateway path.");
      String query = incoming.getQueryString();
      URI target = URI.create(route.upstreamUrl() + suffix + (query == null ? "" : "?" + query));
      byte[] body = incoming.getInputStream().readNBytes(MAX_BYTES + 1);
      if (body.length > MAX_BYTES)
        throw new ApiException(
            HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Request exceeds 4 MiB.");
      var admission = policies.reserve(caller, version);
      if (!admission.allowed()) {
        status = 429;
        reason = "RATE_LIMIT_EXCEEDED";
        long retrySeconds = admission.waitMs() / 1000;
        if (admission.waitMs() % 1000 != 0) retrySeconds++;
        return ResponseEntity.status(status)
            .header("Retry-After", Long.toString(Math.max(1, retrySeconds)))
            .header("Cache-Control", "no-store").build();
      }
      var builder =
          HttpRequest.newBuilder(target)
              .timeout(Duration.ofMillis(route.timeoutMs()))
              .method(
                  incoming.getMethod(),
                  body.length == 0
                      ? HttpRequest.BodyPublishers.noBody()
                      : HttpRequest.BodyPublishers.ofByteArray(body));
      Set<String> blocked = blocked(incoming.getHeader("Connection"));
      var names = incoming.getHeaderNames();
      while (names.hasMoreElements()) {
        String name = names.nextElement();
        if (!blocked.contains(name.toLowerCase(Locale.ROOT))) {
          var values = incoming.getHeaders(name);
          while (values.hasMoreElements()) builder.header(name, values.nextElement());
        }
      }
      upstreamCredentials.apply(builder, target);
      var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
      byte[] bytes;
      try (InputStream stream = response.body()) {
        bytes = stream.readNBytes(MAX_BYTES + 1);
      }
      if (bytes.length > MAX_BYTES)
        throw new ApiException(
            HttpStatus.BAD_GATEWAY, "UPSTREAM_TOO_LARGE", "Upstream response exceeds 4 MiB.");
      status = response.statusCode();
      var headers = new HttpHeaders();
      Set<String> responseBlocked =
          blocked(response.headers().firstValue("Connection").orElse(null));
      response
          .headers()
          .map()
          .forEach(
              (name, values) -> {
                if (!responseBlocked.contains(name.toLowerCase(Locale.ROOT)))
                  headers.put(name, values);
              });
      headers.setCacheControl("no-store");
      return ResponseEntity.status(status).headers(headers).body(bytes);
    } catch (java.net.http.HttpTimeoutException timeout) {
      status = 504;
      reason = "UPSTREAM_TIMEOUT";
      throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, reason, "Upstream timed out.");
    } catch (java.io.IOException failure) {
      status = 502;
      reason = "UPSTREAM_UNAVAILABLE";
      throw new ApiException(HttpStatus.BAD_GATEWAY, reason, "Upstream is unavailable.");
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      status = 503;
      reason = "REQUEST_INTERRUPTED";
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, reason, "Request interrupted.");
    } catch (ApiException rejected) {
      status = rejected.status.value();
      reason = rejected.code;
      throw rejected;
    } finally {
      events.record(
          caller,
          eventVersion,
          incoming.getMethod(),
          status,
          (System.nanoTime() - start) / 1_000_000,
          reason);
    }
  }

  private Set<String> blocked(String connection) {
    var result = new HashSet<>(HOP_HEADERS);
    if (connection != null)
      for (String header : connection.split(","))
        result.add(header.trim().toLowerCase(Locale.ROOT));
    return result;
  }
}
