package com.hps.powerconnect;

/** Allows a quota-sized burst, then refills quota tokens per period. */
final class TokenBucketRateLimiterService implements RateLimiter {
  @Override
  public RateBudget.Decision decide(
      int quota, long periodMs, RateBudget.State prior, long nowMs) {
    // One token costs periodMs units; each elapsed millisecond supplies quota units.
    long capacityUnits = quota * periodMs;
    if (prior.admissions() != null || prior.units() < 0 || prior.units() > capacityUnits)
      throw new IllegalArgumentException("Invalid token-bucket state.");

    long effectiveNowMs = Math.max(nowMs, prior.mark());
    long availableUnits;
    if (prior.mark() < 0) {
      availableUnits = capacityUnits;
    } else {
      long elapsedMs = Math.min(periodMs, effectiveNowMs - prior.mark());
      availableUnits = Math.min(capacityUnits, prior.units() + elapsedMs * quota);
    }

    boolean allowed = availableUnits >= periodMs;
    long retryMs = allowed ? 0 : (periodMs - availableUnits + quota - 1) / quota;
    if (!allowed) {
      long rollbackMs = effectiveNowMs - nowMs;
      retryMs = rollbackMs > Long.MAX_VALUE - retryMs ? Long.MAX_VALUE : rollbackMs + retryMs;
    }
    long remainingUnits = allowed ? availableUnits - periodMs : availableUnits;
    // Save refill progress on rejection too, so a later attempt never refills twice.
    var state = new RateBudget.State(effectiveNowMs, remainingUnits, null);
    return new RateBudget.Decision(allowed, retryMs, state);
  }
}
