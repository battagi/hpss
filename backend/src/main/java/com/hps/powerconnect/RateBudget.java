package com.hps.powerconnect;

/** Deterministic admission decisions; the caller owns locking and persistence. */
final class RateBudget {
  enum Algorithm {
    FIXED_WINDOW,
    SLIDING_WINDOW_LOG,
    TOKEN_BUCKET,
    LEAKY_BUCKET
  }

  record State(long mark, long units, String admissions) {
    static State empty() {
      return new State(-1, 0, null);
    }
  }

  record Decision(boolean allowed, long waitMs, State state) {}

  private static final RateLimiter FIXED_WINDOW = new FixedWindowRateLimiterService();
  private static final RateLimiter SLIDING_WINDOW = new SlidingWindowRateLimiterService();
  private static final RateLimiter TOKEN_BUCKET = new TokenBucketRateLimiterService();
  private static final RateLimiter LEAKY_BUCKET = new LeakyBucketRateLimiterService();

  private RateBudget() {}

  static void validate(Algorithm algorithm, int quota, long periodMs) {
    if (algorithm == null) throw new IllegalArgumentException("Rate-limit algorithm is required.");
    if (quota < 1 || quota > 200)
      throw new IllegalArgumentException("Rate-limit quota must be between 1 and 200.");
    if (periodMs < 1 || periodMs > 86_400_000L)
      throw new IllegalArgumentException("Rate-limit period must be between 1 ms and 24 hours.");
  }

  static Decision decide(Algorithm algorithm, int quota, long periodMs, State prior, long nowMs) {
    validate(algorithm, quota, periodMs);
    if (prior == null) throw new IllegalArgumentException("Rate-limit state is required.");
    if (nowMs < 0) throw new IllegalArgumentException("Rate-limit time cannot be negative.");
    if (prior.mark() < -1)
      throw new IllegalArgumentException("Rate-limit state has an invalid time marker.");
    if (prior.mark() == -1 && (prior.units() != 0 || prior.admissions() != null))
      throw new IllegalArgumentException("Fresh rate-limit state must be empty.");

    RateLimiter limiter =
        switch (algorithm) {
          case FIXED_WINDOW -> FIXED_WINDOW;
          case SLIDING_WINDOW_LOG -> SLIDING_WINDOW;
          case TOKEN_BUCKET -> TOKEN_BUCKET;
          case LEAKY_BUCKET -> LEAKY_BUCKET;
        };
    return limiter.decide(quota, periodMs, prior, nowMs);
  }
}
