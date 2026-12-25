package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class RateBudgetTest {
  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void admitsExactlyTheConfiguredCapacityAtEpochZero(RateBudget.Algorithm algorithm) {
    var state = admitBurst(algorithm, 3, 1000, RateBudget.State.empty(), 0, 3);

    var rejected = RateBudget.decide(algorithm, 3, 1000, state, 0);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs())
        .isEqualTo(
            switch (algorithm) {
              case FIXED_WINDOW, SLIDING_WINDOW_LOG -> 1000;
              case TOKEN_BUCKET, LEAKY_BUCKET -> 334;
            });
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void rejectedCallsDoNotChargeTheBudgetAgain(RateBudget.Algorithm algorithm) {
    var state = admitBurst(algorithm, 1, 1000, RateBudget.State.empty(), 0, 1);
    for (long now : new long[] {100, 500, 999}) {
      var rejected = RateBudget.decide(algorithm, 1, 1000, state, now);
      assertThat(rejected.allowed()).as("rejection at %s ms", now).isFalse();
      assertThat(rejected.waitMs()).isEqualTo(1000 - now);
      state = rejected.state();
    }

    var recovered = RateBudget.decide(algorithm, 1, 1000, state, 1000);
    assertThat(recovered.allowed()).isTrue();
    assertThat(recovered.waitMs()).isZero();
    assertThat(RateBudget.decide(algorithm, 1, 1000, recovered.state(), 1000).allowed())
        .isFalse();
  }

  @Test
  void fixedWindowResetsAtTheAlignedBoundary() {
    var state =
        admitBurst(
            RateBudget.Algorithm.FIXED_WINDOW, 2, 1000, RateBudget.State.empty(), 999, 2);
    var rejected = RateBudget.decide(RateBudget.Algorithm.FIXED_WINDOW, 2, 1000, state, 999);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs()).isEqualTo(1);

    state = admitBurst(RateBudget.Algorithm.FIXED_WINDOW, 2, 1000, rejected.state(), 1000, 2);
    assertThat(RateBudget.decide(RateBudget.Algorithm.FIXED_WINDOW, 2, 1000, state, 1001).allowed())
        .isFalse();
  }

  @Test
  void slidingWindowExpiresStaggeredAdmissionsIndividually() {
    var algorithm = RateBudget.Algorithm.SLIDING_WINDOW_LOG;
    var state = RateBudget.State.empty();
    for (long now : new long[] {0, 200, 400}) {
      state = admitBurst(algorithm, 3, 1000, state, now, 1);
    }

    var rejected = RateBudget.decide(algorithm, 3, 1000, state, 999);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs()).isEqualTo(1);
    state = admitBurst(algorithm, 3, 1000, rejected.state(), 1000, 1);

    rejected = RateBudget.decide(algorithm, 3, 1000, state, 1001);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs()).isEqualTo(199);
    admitBurst(algorithm, 3, 1000, rejected.state(), 1200, 1);
  }

  @ParameterizedTest
  @EnumSource(
      value = RateBudget.Algorithm.class,
      names = {"TOKEN_BUCKET", "LEAKY_BUCKET"})
  void bucketsPreserveFractionalRefillAndDrain(RateBudget.Algorithm algorithm) {
    var state = admitBurst(algorithm, 3, 1000, RateBudget.State.empty(), 0, 3);
    for (long[] boundary : new long[][] {{333, 334}, {666, 667}, {999, 1000}}) {
      var rejected = RateBudget.decide(algorithm, 3, 1000, state, boundary[0]);
      assertThat(rejected.allowed()).as("before recovery at %s ms", boundary[1]).isFalse();
      assertThat(rejected.waitMs()).isEqualTo(1);
      state = admitBurst(algorithm, 3, 1000, rejected.state(), boundary[1], 1);
    }
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void longIdleTimeNeverAccumulatesMoreThanCapacity(RateBudget.Algorithm algorithm) {
    var state = admitBurst(algorithm, 3, 1000, RateBudget.State.empty(), 0, 3);
    state = admitBurst(algorithm, 3, 1000, state, 1_000_000, 3);
    assertThat(RateBudget.decide(algorithm, 3, 1000, state, 1_000_000).allowed()).isFalse();
  }

  @ParameterizedTest
  @EnumSource(
      value = RateBudget.Algorithm.class,
      names = {"FIXED_WINDOW", "SLIDING_WINDOW_LOG"})
  void movingTheClockBackwardDoesNotReopenQuota(RateBudget.Algorithm algorithm) {
    var state = admitBurst(algorithm, 2, 1000, RateBudget.State.empty(), 1100, 2);
    var rejected = RateBudget.decide(algorithm, 2, 1000, state, 100);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs()).isPositive();
    admitBurst(algorithm, 2, 1000, rejected.state(), 2100, 1);
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void retryAfterIncludesTheTimeLostToClockRollback(RateBudget.Algorithm algorithm) {
    var state = admitBurst(algorithm, 1, 1000, RateBudget.State.empty(), 1000, 1);
    var rejected = RateBudget.decide(algorithm, 1, 1000, state, 900);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs()).isEqualTo(1100);
  }

  @ParameterizedTest
  @EnumSource(RateBudget.Algorithm.class)
  void maximumPolicyValuesDoNotOverflow(RateBudget.Algorithm algorithm) {
    var state = admitBurst(algorithm, 200, 86_400_000, RateBudget.State.empty(), 0, 200);
    var rejected = RateBudget.decide(algorithm, 200, 86_400_000, state, 0);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs()).isPositive();
  }

  @Test
  void leakyBucketRetainsPreviouslyPersistedVirtualDepartureTimes() {
    // A legacy full two-request bucket has departures at 1500 and 2000 ms.
    var state = new RateBudget.State(2000, 0, null);
    var rejected = RateBudget.decide(RateBudget.Algorithm.LEAKY_BUCKET, 2, 1000, state, 1499);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.waitMs()).isEqualTo(1);

    var recovered =
        RateBudget.decide(RateBudget.Algorithm.LEAKY_BUCKET, 2, 1000, rejected.state(), 1500);
    assertThat(recovered.allowed()).isTrue();
    assertThat(recovered.waitMs()).isZero();
    assertThat(
            RateBudget.decide(
                    RateBudget.Algorithm.LEAKY_BUCKET, 2, 1000, recovered.state(), 1500)
                .allowed())
        .isFalse();
  }

  @ParameterizedTest
  @MethodSource("invalidArguments")
  void invalidArgumentsCannotBypassRateLimiting(
      RateBudget.Algorithm algorithm, int quota, long period, RateBudget.State state, long now) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> RateBudget.decide(algorithm, quota, period, state, now));
  }

  static Stream<Arguments> invalidArguments() {
    var algorithm = RateBudget.Algorithm.TOKEN_BUCKET;
    var state = RateBudget.State.empty();
    return Stream.of(
        Arguments.of(null, 3, 1000L, state, 0L),
        Arguments.of(algorithm, 3, 1000L, null, 0L),
        Arguments.of(algorithm, -1, 1000L, state, 0L),
        Arguments.of(algorithm, 0, 1000L, state, 0L),
        Arguments.of(algorithm, 201, 1000L, state, 0L),
        Arguments.of(algorithm, 3, -1L, state, 0L),
        Arguments.of(algorithm, 3, 0L, state, 0L),
        Arguments.of(algorithm, 3, 86_400_001L, state, 0L),
        Arguments.of(algorithm, 3, 1000L, state, -1L));
  }

  private static RateBudget.State admitBurst(
      RateBudget.Algorithm algorithm,
      int quota,
      long period,
      RateBudget.State state,
      long now,
      int count) {
    for (int request = 0; request < count; request++) {
      var admitted = RateBudget.decide(algorithm, quota, period, state, now);
      assertThat(admitted.allowed()).as("%s request %s at %s ms", algorithm, request + 1, now)
          .isTrue();
      assertThat(admitted.waitMs()).as("admitted requests are forwarded immediately").isZero();
      state = admitted.state();
    }
    return state;
  }
}
