package com.hps.powerconnect;

/** Admits immediately while a quota-sized bucket has room; it never queues requests. */
final class LeakyBucketRateLimiterService implements RateLimiter {
  @Override
  public RateBudget.Decision decide(
      int quota, long periodMs, RateBudget.State prior, long nowMs) {
    if (prior.admissions() != null || prior.units() < 0 || prior.units() >= quota)
      throw new IllegalArgumentException("Invalid leaky-bucket state.");

    // mark is the virtual drain time; units preserves its fractional millisecond.
    // This also honors the future drain times written by the previous implementation.
    long drainDelayMs = prior.mark() < nowMs ? 0 : prior.mark() - nowMs;
    long remainderUnits = prior.mark() < nowMs ? 0 : prior.units();
    long maximumDebtBeforeAdmission = (quota - 1L) * periodMs;
    long maximumDelayMs = maximumDebtBeforeAdmission / quota;
    long maximumRemainder = maximumDebtBeforeAdmission % quota;

    // Compare the quotient/remainder first to avoid overflow after a large clock rollback.
    if (drainDelayMs > maximumDelayMs
        || (drainDelayMs == maximumDelayMs && remainderUnits > maximumRemainder)) {
      long retryMs =
          drainDelayMs - maximumDelayMs + (remainderUnits > maximumRemainder ? 1 : 0);
      return new RateBudget.Decision(false, retryMs, prior);
    }

    long debtUnits = drainDelayMs * quota + remainderUnits;
    long admittedDebtUnits = debtUnits + periodMs;
    long nextDrainDelayMs = admittedDebtUnits / quota;
    if (nowMs > Long.MAX_VALUE - nextDrainDelayMs)
      throw new IllegalArgumentException("Leaky-bucket drain time exceeds the supported clock.");
    var state =
        new RateBudget.State(
            nowMs + nextDrainDelayMs, admittedDebtUnits % quota, null);
    return new RateBudget.Decision(true, 0, state);
  }
}
