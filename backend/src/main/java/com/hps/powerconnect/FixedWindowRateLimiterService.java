package com.hps.powerconnect;

/** Counts admissions within aligned clock windows. */
final class FixedWindowRateLimiterService implements RateLimiter {
  @Override
  public RateBudget.Decision decide(
      int quota, long periodMs, RateBudget.State prior, long nowMs) {
    if (prior.admissions() != null || prior.units() < 0 || prior.units() > quota)
      throw new IllegalArgumentException("Invalid fixed-window state.");
    if (prior.mark() > Long.MAX_VALUE / periodMs)
      throw new IllegalArgumentException("Invalid fixed-window index.");

    long currentWindow = nowMs / periodMs;
    // A clock adjustment must not reopen an earlier window's budget.
    long window = Math.max(currentWindow, prior.mark());
    long admitted = window == prior.mark() ? prior.units() : 0;
    if (admitted >= quota) {
      long windowStartMs = window * periodMs;
      long retryMs;
      if (nowMs >= windowStartMs) {
        retryMs = periodMs - (nowMs - windowStartMs);
      } else {
        long untilWindowStartsMs = windowStartMs - nowMs;
        retryMs =
            untilWindowStartsMs > Long.MAX_VALUE - periodMs
                ? Long.MAX_VALUE
                : untilWindowStartsMs + periodMs;
      }
      return new RateBudget.Decision(false, retryMs, prior);
    }
    return new RateBudget.Decision(true, 0, new RateBudget.State(window, admitted + 1, null));
  }
}
