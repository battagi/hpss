package com.hps.powerconnect;

import java.util.ArrayDeque;
import java.util.stream.Collectors;

/** Keeps only admitted request times in the rolling interval (now - period, now]. */
final class SlidingWindowRateLimiterService implements RateLimiter {
  @Override
  public RateBudget.Decision decide(
      int quota, long periodMs, RateBudget.State prior, long nowMs) {
    if (prior.units() != 0) throw new IllegalArgumentException("Invalid sliding-window state.");
    var timestamps = new ArrayDeque<Long>();
    long newestTimestamp = -1;
    if (prior.admissions() != null) {
      String[] stored = prior.admissions().split(",", -1);
      if (stored.length > 200)
        throw new IllegalArgumentException("Sliding-window state exceeds 200 admissions.");
      for (String value : stored) {
        final long timestamp;
        try {
          timestamp = Long.parseLong(value);
        } catch (NumberFormatException invalid) {
          throw new IllegalArgumentException("Invalid sliding-window timestamp.");
        }
        if (timestamp < 0 || timestamp < newestTimestamp)
          throw new IllegalArgumentException("Sliding-window timestamps must be chronological.");
        timestamps.addLast(timestamp);
        newestTimestamp = timestamp;
      }
    }

    // Older stored logs used mark=0. Their newest admission still protects against rollback.
    long effectiveNowMs = Math.max(nowMs, Math.max(prior.mark(), newestTimestamp));
    long cutoffMs = effectiveNowMs - periodMs;
    while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoffMs) timestamps.removeFirst();

    boolean allowed = timestamps.size() < quota;
    long retryMs = allowed ? 0 : periodMs - (effectiveNowMs - timestamps.peekFirst());
    if (!allowed) {
      long rollbackMs = effectiveNowMs - nowMs;
      retryMs = rollbackMs > Long.MAX_VALUE - retryMs ? Long.MAX_VALUE : rollbackMs + retryMs;
    }
    if (allowed) timestamps.addLast(effectiveNowMs);
    String admissions =
        timestamps.stream().map(String::valueOf).collect(Collectors.joining(","));
    var state = new RateBudget.State(effectiveNowMs, 0, admissions.isEmpty() ? null : admissions);
    return new RateBudget.Decision(allowed, retryMs, state);
  }
}
