package com.hps.powerconnect;

/** A stateless algorithm operating on one client's persisted budget. */
interface RateLimiter {
  RateBudget.Decision decide(int quota, long periodMs, RateBudget.State prior, long nowMs);
}
