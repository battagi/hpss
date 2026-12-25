package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    properties =
        "spring.datasource.url=jdbc:h2:mem:rate-policy-test;DB_CLOSE_DELAY=-1;MODE=Oracle")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(RatePoliciesIntegrationTest.TimeConfiguration.class)
class RatePoliciesIntegrationTest {
  @Autowired RatePolicies policies;
  @Autowired ApiKeyService keys;
  @Autowired CatalogService catalog;
  @Autowired AccountStore accounts;
  @Autowired JdbcClient db;
  @Autowired MockMvc mvc;
  @Autowired MutableClock clock;
  @Autowired PlatformTransactionManager transactions;
  String actor, version, otherVersion, keyId;
  ApiKeyService.Issued key;

  @BeforeEach
  void seed() {
    clock.set(Instant.now());
    actor = accounts.byEmail("admin@powerconnect.local").orElseThrow().id();
    String api =
        catalog.save(actor, null, "Rate test " + UUID.randomUUID(), "No upstream calls", true)
            .id();
    version =
        catalog.saveVersion(actor, api, null, "v1", "http://localhost:9099/echo", true, 1000, null)
            .id();
    otherVersion =
        catalog.saveVersion(actor, api, null, "v2", "http://localhost:9099/echo", true, 1000, null)
            .id();
    key = issueKey("Main client");
    keyId = key.key().id();
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void simultaneousReservationsShareOneBudget(RateBudget.Algorithm algorithm) throws Exception {
    policies.save(keyId, version, new RatePolicies.Input(algorithm, 6, 60));
    var workers = Executors.newFixedThreadPool(7);
    var ready = new CountDownLatch(7);
    var start = new CountDownLatch(1);
    try {
      List<Future<RateBudget.Decision>> results = new ArrayList<>();
      for (int request = 0; request < 7; request++) {
        results.add(
            workers.submit(
                () -> {
                  ready.countDown();
                  start.await();
                  return policies.reserve(keyId, version);
                }));
      }
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      List<RateBudget.Decision> decisions = new ArrayList<>();
      for (var result : results) decisions.add(result.get(15, TimeUnit.SECONDS));
      assertThat(decisions.stream().filter(RateBudget.Decision::allowed).count()).isEqualTo(6);
      assertThat(decisions.stream().filter(d -> !d.allowed()).count()).isEqualTo(1);
      assertThat(decisions.stream().filter(RateBudget.Decision::allowed))
          .allSatisfy(decision -> assertThat(decision.waitMs()).isZero());
      assertThat(decisions.stream().filter(d -> !d.allowed()))
          .allSatisfy(decision -> assertThat(decision.waitMs()).isPositive());
    } finally {
      start.countDown();
      workers.shutdownNow();
    }
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void clientsAndApiVersionsHaveIndependentBudgets(RateBudget.Algorithm algorithm) {
    var independent = issueKey("Independent client");
    var input = new RatePolicies.Input(algorithm, 1, 60);
    policies.save(keyId, version, input);
    policies.save(keyId, otherVersion, input);
    policies.save(independent.key().id(), version, input);

    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    assertThat(policies.reserve(keyId, version).allowed()).isFalse();
    assertThat(policies.reserve(independent.key().id(), version).allowed()).isTrue();
    assertThat(policies.reserve(keyId, otherVersion).allowed()).isTrue();
    assertThat(policies.reserve(keyId, version).allowed()).isFalse();
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void savingResetsStateAndRemovingThePolicyRestoresUnlimitedAccess(
      RateBudget.Algorithm algorithm) {
    var input = new RatePolicies.Input(algorithm, 1, 60);
    policies.save(keyId, version, input);
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    assertThat(policies.reserve(keyId, version).allowed()).isFalse();

    policies.save(keyId, version, input);
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    assertThat(policies.reserve(keyId, version).allowed()).isFalse();

    var algorithms = RateBudget.Algorithm.values();
    var replacement = algorithms[(algorithm.ordinal() + 1) % algorithms.length];
    policies.save(keyId, version, new RatePolicies.Input(replacement, 2, 60));
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    assertThat(policies.reserve(keyId, version).allowed()).isFalse();
    assertThat(policies.list())
        .filteredOn(policy -> policy.keyId().equals(keyId) && policy.versionId().equals(version))
        .containsExactly(new RatePolicies.Policy(keyId, version, replacement.name(), 2, 60));

    policies.remove(keyId, version);
    for (int request = 0; request < 3; request++) {
      var admitted = policies.reserve(keyId, version);
      assertThat(admitted.allowed()).isTrue();
      assertThat(admitted.waitMs()).isZero();
    }
    assertThat(policies.list())
        .noneMatch(policy -> policy.keyId().equals(keyId) && policy.versionId().equals(version));
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void rotationPreservesConsumptionAndRejectsPreviouslyAuthenticatedOldKeys(
      RateBudget.Algorithm algorithm) {
    policies.save(keyId, version, new RatePolicies.Input(algorithm, 2, 60));
    String previouslyAuthenticated = keys.authenticate(key.secret(), version);
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    var beforeRotation = policies.reserve(keyId, version);
    assertThat(beforeRotation.allowed()).isFalse();

    var rotated = keys.rotate(actor, keyId);
    String nextId = keys.authenticate(rotated.secret(), version);
    var inherited = policies.reserve(nextId, version);
    assertThat(inherited.allowed()).isFalse();
    assertThat(inherited.waitMs()).isEqualTo(beforeRotation.waitMs());
    assertApiFailure(
        () -> policies.reserve(previouslyAuthenticated, version), 401, "INVALID_API_KEY");

    clock.advance(Duration.ofSeconds(60));
    assertThat(policies.reserve(nextId, version).allowed()).isTrue();
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void consumptionSurvivesRecreatingTheCoordinator(RateBudget.Algorithm algorithm) {
    policies.save(keyId, version, new RatePolicies.Input(algorithm, 1, 60));
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();

    var recreated = new RatePolicies(db, Optional.of(clock));
    var decision =
        new TransactionTemplate(transactions)
            .execute(transaction -> recreated.reserve(keyId, version));
    assertThat(decision).isNotNull();
    assertThat(decision.allowed()).isFalse();
  }

  @Test
  void reservationsRecheckRevocationAndExpiry() {
    policies.save(keyId, version, new RatePolicies.Input(RateBudget.Algorithm.TOKEN_BUCKET, 3, 60));
    String previouslyAuthenticated = keys.authenticate(key.secret(), version);
    keys.revoke(actor, keyId);
    assertApiFailure(
        () -> policies.reserve(previouslyAuthenticated, version), 401, "INVALID_API_KEY");

    var expiring = issueKey("Expiring client");
    policies.save(
        expiring.key().id(), version,
        new RatePolicies.Input(RateBudget.Algorithm.TOKEN_BUCKET, 3, 60));
    String expiringId = keys.authenticate(expiring.secret(), version);
    clock.set(expiring.key().expiresAt().plusMillis(1));
    assertApiFailure(() -> policies.reserve(expiringId, version), 401, "INVALID_API_KEY");
  }

  @Test
  void unknownKeysAndMissingVersionPermissionsAreDenied() {
    assertApiFailure(
        () -> policies.reserve(UUID.randomUUID().toString(), version), 401, "INVALID_API_KEY");
    var permittedOnlyElsewhere =
        keys.issue(
            actor, "Other version only", "Rate tests", actor,
            Instant.now().plusSeconds(3600), List.of(otherVersion));
    assertApiFailure(
        () -> policies.reserve(permittedOnlyElsewhere.key().id(), version), 401, "INVALID_API_KEY");
  }

  @ParameterizedTest
  @MethodSource("invalidPolicies")
  void invalidDirectPolicyEditsLeaveTheExistingBudgetIntact(RatePolicies.Input input) {
    policies.save(keyId, version, new RatePolicies.Input(RateBudget.Algorithm.TOKEN_BUCKET, 1, 60));
    assertThat(policies.reserve(keyId, version).allowed()).isTrue();
    assertApiFailure(() -> policies.save(keyId, version, input), 400, "INVALID_RATE_POLICY");
    assertThat(policies.reserve(keyId, version).allowed()).isFalse();
  }

  static Stream<Arguments> invalidPolicies() {
    var algorithm = RateBudget.Algorithm.TOKEN_BUCKET;
    return Stream.of(
        Arguments.of((Object) null),
        Arguments.of(new RatePolicies.Input(null, 1, 60)),
        Arguments.of(new RatePolicies.Input(algorithm, 0, 60)),
        Arguments.of(new RatePolicies.Input(algorithm, 201, 60)),
        Arguments.of(new RatePolicies.Input(algorithm, 1, 0)),
        Arguments.of(new RatePolicies.Input(algorithm, 1, 86401)));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"algorithm\":null,\"quota\":1,\"seconds\":60}",
        "{\"algorithm\":\"UNKNOWN\",\"quota\":1,\"seconds\":60}",
        "{\"algorithm\":\"TOKEN_BUCKET\",\"quota\":0,\"seconds\":60}",
        "{\"algorithm\":\"TOKEN_BUCKET\",\"quota\":201,\"seconds\":60}",
        "{\"algorithm\":\"TOKEN_BUCKET\",\"quota\":1,\"seconds\":0}",
        "{\"algorithm\":\"TOKEN_BUCKET\",\"quota\":1,\"seconds\":86401}"
      })
  void invalidHttpPolicyRequestsReturnBadRequest(String body) throws Exception {
    mvc.perform(
            put("/api/rate-policies/" + keyId + "/" + version)
                .with(
                    jwt().jwt(token -> token.subject(actor))
                        .authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")))
                .contentType("application/json")
                .content(body))
        .andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @MethodSource("invalidStoredPolicies")
  void invalidStoredPolicyOrStateFailsClosed(
      String algorithm, int quota, int seconds, long mark, long units, String admissions) {
    db.sql(
            "UPDATE key_permissions SET algorithm=:algorithm,quota=:quota,period_seconds=:seconds,"
                + "bucket_mark=:mark,bucket_units=:units,admissions=:admissions"
                + " WHERE key_id=:key AND api_version_id=:version")
        .param("algorithm", algorithm)
        .param("quota", quota)
        .param("seconds", seconds)
        .param("mark", mark)
        .param("units", units)
        .param("admissions", admissions, java.sql.Types.VARCHAR)
        .param("key", keyId)
        .param("version", version)
        .update();
    assertApiFailure(() -> policies.reserve(keyId, version), 503, "RATE_LIMIT_UNAVAILABLE");
  }

  static Stream<Arguments> invalidStoredPolicies() {
    return Stream.of(
        Arguments.of("UNKNOWN", 1, 60, -1L, 0L, null),
        Arguments.of("TOKEN_BUCKET", 0, 60, -1L, 0L, null),
        Arguments.of("TOKEN_BUCKET", 1, 0, -1L, 0L, null),
        Arguments.of("TOKEN_BUCKET", 1, 60, 0L, -1L, null),
        Arguments.of("SLIDING_WINDOW_LOG", 1, 60, 0L, 0L, "not-a-timestamp"),
        Arguments.of("LEAKY_BUCKET", 1, 60, 0L, 1L, null));
  }

  private ApiKeyService.Issued issueKey(String label) {
    return keys.issue(
        actor, label, "Rate tests", actor, Instant.now().plusSeconds(3600),
        List.of(version, otherVersion));
  }

  private static void assertApiFailure(ThrowingCallable action, int status, String code) {
    assertThatThrownBy(action)
        .isInstanceOfSatisfying(
            ApiException.class,
            failure -> {
              assertThat(failure.status.value()).isEqualTo(status);
              assertThat(failure.code).isEqualTo(code);
            });
  }

  @TestConfiguration
  static class TimeConfiguration {
    @Bean
    MutableClock ratePolicyClock() {
      return new MutableClock();
    }
  }

  static final class MutableClock extends Clock {
    private volatile Instant current = Instant.now();

    void set(Instant instant) {
      current = instant;
    }

    void advance(Duration duration) {
      current = current.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(current, zone);
    }

    @Override
    public Instant instant() {
      return current;
    }
  }
}
