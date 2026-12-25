package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@SpringBootTest(
    properties = "spring.datasource.url=jdbc:h2:mem:gateway-test;DB_CLOSE_DELAY=-1;MODE=Oracle")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class GatewayIntegrationTest {
  // Synthetic credentials exist only in memory; the mock never echoes their values.
  static final String UPSTREAM_TOKEN = TokenSecrets.random();
  static final AtomicInteger upstreamRequests = new AtomicInteger();
  static final java.util.concurrent.ExecutorService upstreamWorkers =
      java.util.concurrent.Executors.newCachedThreadPool();
  static final HttpServer upstream = startUpstream();
  static final String UPSTREAM_ORIGIN = "http://127.0.0.1:" + upstream.getAddress().getPort();
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired CatalogService catalog;
  @Autowired CatalogImportService importer;
  @Autowired ApiKeyService keys;
  @Autowired AccountStore accounts;
  @Autowired RequestEventService events;
  String actor, api, version, key;

  @Autowired RatePolicies ratePolicies;

  @DynamicPropertySource
  static void configureMock(DynamicPropertyRegistry properties) {
    properties.add("apim.gateway.allowed-origins", () -> UPSTREAM_ORIGIN);
    properties.add("apim.upstream-auth.mode", () -> "bearer");
    properties.add("apim.upstream-auth.origin", () -> UPSTREAM_ORIGIN);
    properties.add("apim.upstream-auth.token", () -> UPSTREAM_TOKEN);
  }

  @Test
  void simultaneousRequestsShareOneBudget() throws Exception {
    String id = keys.authenticate(key, version);
    ratePolicies.save(id, version, new RatePolicies.Input(RateBudget.Algorithm.SLIDING_WINDOW_LOG, 6, 60));
    var workers = java.util.concurrent.Executors.newFixedThreadPool(7);
    var start = new java.util.concurrent.CountDownLatch(1);
    try {
      var results = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
      for (int i = 0; i < 7; i++) {
        results.add(workers.submit(() -> {
          start.await();
          return mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", key))
              .andReturn().getResponse().getStatus();
        }));
      }
      start.countDown();
      var codes = new java.util.ArrayList<Integer>();
      for (var result : results) codes.add(result.get(15, java.util.concurrent.TimeUnit.SECONDS));
      assertThat(codes).containsExactlyInAnyOrder(201,201,201,201,201,201,429);
      String second = keys.issue(actor,"Independent","Test",actor,Instant.now().plusSeconds(300),List.of(version)).secret();
      mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", second)).andExpect(status().isCreated());
      String rotated = keys.rotate(actor, id).secret();
      mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", rotated)).andExpect(status().isTooManyRequests());
    } finally {
      workers.shutdownNow();
    }
  }

  static HttpServer startUpstream() {
    final HttpServer server;
    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    } catch (java.io.IOException failure) {
      throw new ExceptionInInitializerError("Cannot start local test upstream");
    }
    server.setExecutor(upstreamWorkers);
    server.createContext(
        "/echo",
        exchange -> {
          try {
            upstreamRequests.incrementAndGet();
            if (exchange.getRequestURI().getPath().endsWith("/slow")) Thread.sleep(500);
            String body =
                new String(
                    exchange.getRequestBody().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            boolean tokenAccepted =
                ("Bearer " + UPSTREAM_TOKEN)
                    .equals(exchange.getRequestHeaders().getFirst("Authorization"));
            boolean keyPresent = exchange.getRequestHeaders().containsKey("X-API-Key");
            boolean cookiePresent = exchange.getRequestHeaders().containsKey("Cookie");
            var payload =
                Map.of(
                    "method",
                    exchange.getRequestMethod(),
                    "path",
                    exchange.getRequestURI().getRawPath(),
                    "query",
                    exchange.getRequestURI().getRawQuery() == null
                        ? ""
                        : exchange.getRequestURI().getRawQuery(),
                    "body",
                    body,
                    "tokenAccepted", tokenAccepted,
                    "apiKeyPresent", keyPresent,
                    "cookiePresent", cookiePresent,
                    "authorizationHeaderCount",
                    exchange.getRequestHeaders().getOrDefault("Authorization", List.of()).size());
            byte[] bytes = new ObjectMapper().writeValueAsBytes(payload);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(
                tokenAccepted && !keyPresent && !cookiePresent ? 201 : 401, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
          } catch (Exception ignored) {
            exchange.close();
          }
        });
    server.start();
    return server;
  }

  @AfterAll
  static void stop() {
    upstream.stop(0);
    upstreamWorkers.shutdownNow();
  }

  @BeforeEach
  void seed() {
    actor = accounts.byEmail("admin@powerconnect.local").orElseThrow().id();
    api =
        catalog
            .save(actor, null, "Demo " + java.util.UUID.randomUUID(), "Test upstream", true)
            .id();
    version =
        catalog
            .saveVersion(actor, api, null, "v1", upstreamUrl(), true, 1000, null)
            .id();
    key =
        keys.issue(
                actor,
                "Test key",
                "Test application",
                actor,
                Instant.now().plusSeconds(3600),
                List.of(version))
            .secret();
  }

  @Test
  void importedCatalogueRouteUsesExistingApiKeysGatewayAndLegacyMapping() throws Exception {
    String name = "Imported gateway " + java.util.UUID.randomUUID();
    String operationUrl = upstreamUrl() + "/SearchTransactions/V4";
    assertThat(importer.importEntries(actor, List.of(new CatalogImportService.Entry(
        name, "Imported route", "v3.5", operationUrl, null))).versionsCreated()).isEqualTo(1);
    var importedApi = catalog.list().stream().filter(item -> item.name().equals(name))
        .findFirst().orElseThrow();
    var route = catalog.versions(importedApi.id()).get(0);
    var importedKey = keys.issue(actor, "Imported API key", "Import test", actor,
        Instant.now().plusSeconds(300), List.of(route.id())).secret();
    mvc.perform(post("/gateway/" + route.id())
            .queryParam("page", "1")
            .header("X-API-Key", importedKey)
            .contentType("application/json")
            .content("{\"imported\":true}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.method").value("POST"))
        .andExpect(jsonPath("$.path").value("/echo/SearchTransactions/V4"))
        .andExpect(jsonPath("$.query").value("page=1"))
        .andExpect(jsonPath("$.body").value("{\"imported\":true}"))
        .andExpect(jsonPath("$.tokenAccepted").value(true));
    assertThat(db.sql("SELECT COUNT(*) FROM api_versions v JOIN API_M_SERVICE_UNITS s"
        + " ON s.ID=v.legacy_service_id WHERE v.id=:id AND s.WEB_SERVICE_NAME=:name"
        + " AND s.WEB_SERVICE_URL=:route AND s.DESTINATION_URI=:url")
        .param("id", route.id()).param("name", name)
        .param("route", "/gateway/" + route.id()).param("url", operationUrl)
        .query(Long.class).single()).isEqualTo(1);
  }

  @Test
  void forwardsMethodPathQueryBodyStatusAndStripsCredentials() throws Exception {
    var result =
        mvc.perform(
                post("/gateway/" + version + "/resource")
                    .queryParam("q", "a b")
                    .header("X-API-Key", key)
                    .header("Cookie", "private=value")
                    .contentType("application/json")
                    .content("{\"hello\":true}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.method").value("POST"))
            .andExpect(jsonPath("$.path").value("/echo/resource"))
            .andExpect(jsonPath("$.tokenAccepted").value(true))
            .andExpect(jsonPath("$.apiKeyPresent").value(false))
            .andExpect(jsonPath("$.cookiePresent").value(false))
            .andExpect(jsonPath("$.authorizationHeaderCount").value(1))
            .andExpect(jsonPath("$.body").value("{\"hello\":true}"))
            .andReturn();
    assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
    String outbox =
        db.sql("SELECT payload FROM event_outbox ORDER BY event_id")
            .query(String.class)
            .list()
            .toString();
    assertThat(outbox.contains(key) || outbox.contains(UPSTREAM_TOKEN)).isFalse();
    assertThat(outbox).doesNotContain("private=value", "hello");
  }

  @Test
  void forwardsOnlyTheServerTokenEvenWhenAnAdminJwtAndConnectionHeaderAreSupplied()
      throws Exception {
    var login =
        mvc.perform(
                post("/api/auth/login")
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "email", "admin@powerconnect.local",
                                "password", "LocalDemo!2026"))))
            .andExpect(status().isOk())
            .andReturn();
    String adminToken =
        json.readTree(login.getResponse().getContentAsString()).get("accessToken").asText();
    var result =
        mvc.perform(
                get("/gateway/" + version + "/ping")
                    .header("X-API-Key", key)
                    .header("Authorization", "Bearer " + adminToken)
                    .header("Cookie", "private=value")
                    .header("Connection", "Authorization, X-API-Key, Cookie"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tokenAccepted").value(true))
            .andExpect(jsonPath("$.apiKeyPresent").value(false))
            .andExpect(jsonPath("$.cookiePresent").value(false))
            .andExpect(jsonPath("$.authorizationHeaderCount").value(1))
            .andReturn();
    String response = result.getResponse().getContentAsString();
    String events =
        db.sql("SELECT payload FROM event_outbox").query(String.class).list().toString();
    assertThat(response.contains(UPSTREAM_TOKEN) || response.contains(adminToken)).isFalse();
    assertThat(
            events.contains(UPSTREAM_TOKEN) || events.contains(adminToken) || events.contains(key))
        .isFalse();
  }

  @Test
  void missingOrMismatchedUpstreamCredentialsFailClosedBeforeContactingTheService()
      throws Exception {
    var invalidCredentials =
        List.of(
            new UpstreamCredentials("bearer", UPSTREAM_ORIGIN, ""),
            new UpstreamCredentials("bearer", "", UPSTREAM_TOKEN),
            new UpstreamCredentials("bearer", "https://other.example.test", UPSTREAM_TOKEN),
            new UpstreamCredentials("bearer", UPSTREAM_ORIGIN, UPSTREAM_TOKEN + "\r\n"),
            new UpstreamCredentials("unknown", UPSTREAM_ORIGIN, UPSTREAM_TOKEN));
    int requestsBefore = upstreamRequests.get();
    for (var credentials : invalidCredentials) {
      var configuredGateway =
          MockMvcBuilders.standaloneSetup(
                  new GatewayController(catalog, keys, events, db, ratePolicies, credentials))
              .setControllerAdvice(new ApiErrors())
              .build();
      var result =
          configuredGateway
              .perform(get("/gateway/" + version + "/ping").header("X-API-Key", key))
              .andExpect(status().isServiceUnavailable())
              .andExpect(jsonPath("$.code").value("UPSTREAM_AUTH_UNAVAILABLE"))
              .andReturn();
      String response = result.getResponse().getContentAsString();
      assertThat(response.contains(UPSTREAM_TOKEN) || response.contains(UPSTREAM_ORIGIN)).isFalse();
    }
    assertThat(upstreamRequests.get()).isEqualTo(requestsBefore);
  }

  @Test
  void upstreamCredentialOriginUsesNormalizedPortsAndRejectsUnsafeTransportOrScopes() {
    var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://example.test/path"));
    new UpstreamCredentials("bearer", "https://EXAMPLE.test:443/", UPSTREAM_TOKEN)
        .apply(request, java.net.URI.create("https://example.test/path?sample=1"));
    assertThat(
            request.build().headers().firstValue("Authorization")
                .map(value -> value.equals("Bearer " + UPSTREAM_TOKEN)).orElse(false))
        .isTrue();

    for (String unsafeOrigin :
        List.of(
            "http://example.test",
            "https://example.test/path",
            "https://user@example.test",
            "https://example.test?query=1",
            "https://example.test#fragment",
            "https://example.test:444",
            "ftp://example.test")) {
      java.net.URI target =
          unsafeOrigin.startsWith("http://")
              ? java.net.URI.create("http://example.test/path")
              : java.net.URI.create("https://example.test/path");
      try {
        new UpstreamCredentials("bearer", unsafeOrigin, UPSTREAM_TOKEN)
            .apply(java.net.http.HttpRequest.newBuilder(target), target);
        fail("Unsafe upstream credential configuration must be rejected");
      } catch (ApiException failure) {
        assertThat(failure.status.value()).isEqualTo(503);
        assertThat(failure.getCause()).isNull();
        assertThat(failure.getMessage().contains(UPSTREAM_TOKEN)).isFalse();
      }
    }

    var unauthenticated =
        java.net.http.HttpRequest.newBuilder(java.net.URI.create(UPSTREAM_ORIGIN));
    new UpstreamCredentials("none", "", "").apply(unauthenticated, java.net.URI.create(UPSTREAM_ORIGIN));
    assertThat(unauthenticated.build().headers().firstValue("Authorization")).isEmpty();
  }

  @Test
  void missingExpiredRevokedAndWrongPermissionKeysAreDenied() throws Exception {
    mvc.perform(get("/gateway/" + version + "/ping")).andExpect(status().isUnauthorized());
    String other =
        catalog
            .saveVersion(actor, api, null, "v2", upstreamUrl(), true, 1000, null)
            .id();
    mvc.perform(get("/gateway/" + other + "/ping").header("X-API-Key", key))
        .andExpect(status().isUnauthorized());
    db.sql("UPDATE api_keys SET expires_at=:expiry WHERE key_hash=:hash")
        .param("expiry", java.sql.Timestamp.from(Instant.now().minusSeconds(1)))
        .param("hash", TokenSecrets.hash(key))
        .update();
    mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", key))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void keyRotationAndRevocationInvalidateOldSecrets() throws Exception {
    String id =
        db.sql("SELECT id FROM api_keys WHERE key_hash=:hash")
            .param("hash", TokenSecrets.hash(key))
            .query(String.class)
            .single();
    var next = keys.rotate(actor, id);
    mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", key))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", next.secret()))
        .andExpect(status().isCreated());
    keys.revoke(actor, next.key().id());
    mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", next.secret()))
        .andExpect(status().isUnauthorized());
    assertThat(json.writeValueAsString(keys.list())).doesNotContain(next.secret(), key, "key_hash");
  }

  @Test
  void disabledApiAndTimeoutAreRecorded() throws Exception {
    catalog.saveVersion(actor, api, version, "v1", upstreamUrl(), true, 100, null);
    mvc.perform(get("/gateway/" + version + "/slow").header("X-API-Key", key))
        .andExpect(status().isGatewayTimeout());
    catalog.save(actor, api, "Disabled " + api, "Disabled", false);
    mvc.perform(get("/gateway/" + version + "/ping").header("X-API-Key", key))
        .andExpect(status().isServiceUnavailable());
    assertThat(
            db.sql("SELECT rejection_reason FROM request_events WHERE api_version_id=:id")
                .param("id", version)
                .query(String.class)
                .list())
        .contains("UPSTREAM_TIMEOUT", "API_DISABLED");
  }

  @Test
  void deletionIsGuardedAndLegacyDdlMappingIsWritten() {
    assertThat(
            db.sql(
                    "SELECT COUNT(*) FROM API_M_SERVICE_UNITS WHERE ID=(SELECT legacy_service_id"
                        + " FROM api_versions WHERE id=:id)")
                .param("id", version)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThatThrownBy(() -> catalog.deleteVersion(actor, version))
        .isInstanceOf(ApiException.class);
    assertThatThrownBy(() -> catalog.delete(actor, api)).isInstanceOf(ApiException.class);
    String unused =
        catalog
            .saveVersion(actor, api, null, "unused", upstreamUrl(), true, 1000, null)
            .id();
    catalog.deleteVersion(actor, unused);
    assertThatThrownBy(() -> catalog.version(unused)).isInstanceOf(ApiException.class);
  }

  @Test
  void onlyExplicitUpstreamOriginsAndValidOpenApiAreAccepted() {
    assertThatThrownBy(
            () ->
                catalog.saveVersion(
                    actor, api, null, "bad", "http://example.org", true, 1000, null))
        .isInstanceOf(ApiException.class);
    assertThatThrownBy(
            () ->
                catalog.saveVersion(
                    actor, api, null, "bad", upstreamUrl(), true, 1000, "{}"))
        .isInstanceOf(ApiException.class);
  }

  private static String upstreamUrl() {
    return UPSTREAM_ORIGIN + "/echo";
  }
}
