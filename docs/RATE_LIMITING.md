# Rate-limiting implementation

The rewrite follows `hps-main`'s four algorithm classes, adapted to this project's authenticated client keys, API versions and database. Only the rate-limiting path is changed.

## Read the code in this order

1. `RateBudget.java` validates the policy and dispatches to one algorithm through `RateLimiter`.
2. `FixedWindowRateLimiterService.java`, `SlidingWindowRateLimiterService.java`, `TokenBucketRateLimiterService.java` and `LeakyBucketRateLimiterService.java` calculate a decision from the policy, previous state and current time. They do not read HTTP requests or change shared state.
3. `RatePolicies.java` locks the key and permission, reads state, calculates the decision and writes state in one transaction. Its optional `Clock` makes integration tests deterministic; normal runs use UTC system time.
4. `GatewayController.java` forwards accepted calls or returns 429 with `Retry-After`. Leaky Bucket accepts immediately when capacity is available.

## Algorithms

| Algorithm | Admission rule | When capacity returns |
| --- | --- | --- |
| Fixed Window | At most `quota` admissions per aligned `periodMs` window | At the next window boundary |
| Sliding Window Log | At most `quota` admission timestamps in `(now - periodMs, now]` | As individual admissions leave that interval |
| Token Bucket | Consume one token from a bucket with capacity `quota` | Refill `quota / periodMs` tokens per millisecond |
| Leaky Bucket | Add one request to a bucket with capacity `quota`, if it fits | Drain `quota / periodMs` requests per millisecond |

Both bucket implementations accept a full initial burst. For example, five simultaneous calls under a 5-per-20-second bucket policy succeed, the sixth is rejected, and one slot returns after four seconds. Leaky Bucket here is an admission meter; it does not queue or pace forwarded requests. With the current equal capacity/refill settings, token and leaky buckets make equivalent admission decisions using different state representations.

## State variables

The existing database columns are retained so key rotation can copy the full policy and consumption together. Local variables in each algorithm describe what those columns mean.

| Algorithm | `mark` (`bucket_mark`) | `units` (`bucket_units`) | `admissions` |
| --- | --- | --- | --- |
| Fixed Window | Aligned window index | Admitted count | Unused |
| Sliding Window | Last observed effective time, in milliseconds | Unused | Ordered admission timestamps |
| Token Bucket | Last refill time, in milliseconds | Token balance scaled by `periodMs` | Unused |
| Leaky Bucket | Virtual time when the bucket will finish draining | Fractional drain-time remainder, less than `quota` | Unused |

Token arithmetic uses integers: one token costs `periodMs` units, and each millisecond refills `quota` units. This retains partial tokens without floating-point rounding. Leaky Bucket stores the quotient and remainder of its drain time for the same reason. Existing future drain times remain charged after the rewrite.

`State.empty()` uses `mark=-1`. Migration V6 converts unused V5 token buckets from their old zero marker, allowing a bucket exhausted at timestamp zero to remain exhausted. Ordinary consumed budgets are retained.

## Correctness improvements

- The entire admission decision is protected by database locks, including concurrent calls and persisted consumption across service restarts.
- Reservation locks the key before its permission, matching rotation. A previously authenticated old-key request is rechecked after that lock and cannot consume an untracked extra request after rotation.
- Rejected requests do not spend capacity. Updated refill times can still be persisted on rejection.
- Clock rollback does not refill tokens or reopen an earlier fixed/sliding window's budget.
- Invalid policy/state and unavailable storage fail before forwarding.
- Leaky Bucket accepts its full configured burst, including policies whose per-request interval exceeds the previous two-second delay cap.

The source's per-process caches, caller-supplied `User-Id` and catch-and-allow error handling are replaced by this project's persisted key/version budgets.

## Verification

`RateBudgetTest` covers exact boundaries, staggered expiration, fractional refill/drain, clock rollback and invalid state. `RatePoliciesIntegrationTest` covers concurrent reservations for all four algorithms, independent budgets, policy reset/removal and key rotation using an isolated H2 database. `GatewayIntegrationTest` covers forwarding and HTTP rejection.

Run the backend suite with `mvn test` from `backend/`. For an HTTP demonstration, start the local services and run `node scripts/run-postman-tests.cjs`; see [the Postman walkthrough](POSTMAN_RATE_LIMITING.md).
