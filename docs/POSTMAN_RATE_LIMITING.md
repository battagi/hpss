# Show rate limiting in Postman

The testing screen in the reference report is Postman. This setup sends real HTTP requests through this project's gateway and shows its actual responses and recorded events.

## Start the local demonstration

On Windows, double-click `START_POSTMAN_TESTS.cmd` in the project folder. Alternatively, run this command from the project directory:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/start-postman-demo.ps1 -OpenPostman
```

The launcher starts the local fictional upstream, backend and frontend as needed. It creates a fresh Desktop import environment at `.tools/postman/PowerConnect.desktop.postman_environment.json`, using the credentials configured for the native instance in `.env.local`. Runtime tokens and client keys start blank; Setup fills them from the current login and demo records. Existing servers are preserved. Use `-PrepareOnly` to generate the environments without starting servers, or `-SkipFrontend` for HTTP tests only.

Finish Postman's welcome screen if this is its first launch. Then choose **Import** and select these two files:

- `postman/PowerConnect-Rate-Limiting.postman_collection.json`
- `.tools/postman/PowerConnect.desktop.postman_environment.json`

Select the imported **PowerConnect local** environment in Postman's environment selector. Its display name may include a local-instance suffix. The safe template at `postman/PowerConnect-Local.postman_environment.json` is an alternative when you want to fill in credentials manually; its password and runtime tokens are blank.

Run the entire collection with **one iteration** and **zero request delay**. The run creates a new fictional API/version and two client keys, proves the scenarios below, and waits automatically for recovery. Allow around a minute, including the recovery waits and HTTP requests. Each new setup run creates new fictional records; they remain available in the API catalogue and Gateway events for review.

The equivalent terminal check is:

```powershell
node scripts/run-postman-tests.cjs
```

The terminal runner saves a summary to `.tools/postman/latest-results.json` and updates its separate `.tools/postman/PowerConnect.local.postman_environment.json` with generated IDs and keys. Use the fresh Desktop environment for imports, then run Setup in Postman itself. This avoids importing an old access token that Postman can bind to a fixed stored secret. The `accessToken` variable must remain an ordinary local variable so each login can update it.

In Postman 12 Local mode, imported requests appear under **Local Items → Collections** and are stored in `postman/collections/`. The generated native environment lives in `postman/environments/`; its local files are ignored because they can contain credentials. No cloud push is needed.

The live local terminal run on 18 December 2026 passed all 38 requests and 102 assertions, including rejection and recovery for all four algorithms. Fixed Window now includes a request that waits for its rejection's `Retry-After` and verifies HTTP 200 after the window resets. The saved [validation results](postman-results.json) contain request names, statuses and assertion outcomes without credentials or response bodies.

The Postman desktop run on 17 December passed the previous collection's 99 assertions with zero errors. The individual Sliding Window example returned five HTTP 200 responses followed by HTTP 429, with all four rejection checks passing. See the [actual Postman screenshot](postman-rate-limit-demo.png). Today's added Fixed Window recovery was verified in the terminal run; its native request is also saved in this machine's Local workspace under `postman/collections/`. Reimport the JSON collection to update any separately imported copy.

## Present the main test to your manager

Keep Postman on one side and the website at `http://localhost:4200/events` on the other. Sign in to the website with the local Admin account.

The collection contains these folders:

| Folder | Demonstration |
| --- | --- |
| `00 - Setup` | Admin login, fictional API/version, main key and independent key |
| `01 - Before rate limiting` | Six calls succeed with no rate policy |
| `02 - Manager demo - Sliding Window (5 in 20 seconds)` | Five calls succeed; the sixth gets 429; a different client still succeeds; the main client recovers after waiting; events record the rejection |
| `03 - Fixed Window (5 in 20 seconds)` | Five admissions, a sixth rejection within one aligned window, and recovery after the window resets |
| `04 - Token Bucket (1 in 5 seconds)` | One token is consumed; the immediate next call is rejected; a later call succeeds |
| `05 - Leaky Bucket (1 in 5 seconds)` | Capacity-one admission, rejection, and recovery |

For a short presentation, run **00 - Setup** first, then run **02 - Manager demo - Sliding Window (5 in 20 seconds)**. Use one iteration and zero delay. You can rerun folder 02 after setup: its first request resets the main client's budget.

Use this explanation:

> This client can make five calls in any rolling 20 seconds. I will send six calls. The gateway forwards the first five and rejects the sixth. Another client can still make a request. After the earlier calls leave the rolling window, the first client can call the API again.

For a screenshot like the report, send requests **01 through 07** in folder 02 in order. Send the five allowed calls and the sixth call quickly, within 20 seconds. On **07 - Sixth request is blocked - 429**, show:

- **Status:** `429 Too Many Requests`.
- **Headers:** a positive `Retry-After`, and `Cache-Control: no-store`.
- **Test Results:** the rejection, retry and response tests pass.
- **Website:** click **Refresh** in Gateway events and show status `429` with outcome `RATE_LIMIT_EXCEEDED`.

Do not resend the policy update between the gateway requests: saving a policy clears its counter. The numbered requests use the same main client key. Request 08 intentionally uses a different key to prove that one client's quota does not block another client.

Request **09 - Wait for Retry-After, then recover - 200** waits automatically before sending. Its pre-request script waits for the preceding rejection's `Retry-After` value, so the same request also works when you click **Send** manually. Request 10 checks the saved rejection in `/api/events`.

The current gateway returns an **empty body** for HTTP 429. The report's screenshot has a JSON error body, but this project's useful evidence is the status, retry header, passing tests, and recorded rejection. The gateway does not currently return remaining-quota headers.

## What the requests send

Administrative requests inherit the collection's Admin Bearer token. The main policy request is:

```http
PUT /api/rate-policies/{keyId}/{versionId}
Authorization: Bearer <admin-access-token>
Content-Type: application/json

{"algorithm":"SLIDING_WINDOW_LOG","quota":5,"seconds":20}
```

Gateway requests use **No Auth** in Postman's Authorization tab and this header:

```http
GET /gateway/{versionId}/ping
X-API-Key: <client-key-secret>
```

The key ID in the policy URL and the key secret in `X-API-Key` are different values. Setup captures both automatically. The upstream service token is configured separately on the backend and is never entered in a gateway request in Postman.

The local environment includes credentials and generated client secrets. Keep that file local; it is under the ignored `.tools/` directory. During a presentation, show the gateway request tabs rather than the login or key-issuance responses.

## Timing and algorithm differences

The main sliding-window test counts admissions in the last 20 seconds, rather than resetting on a global clock boundary. Running the five allowed requests and sixth request slowly can let earlier admissions expire and cause the expected rejection to succeed instead. Run the folder with zero delay, or send its calls quickly.

Fixed Window aligns to wall-clock boundaries. Its first allowed request waits at most about five seconds when necessary to avoid starting a burst near the next boundary. Request 08 waits for the rejected call's `Retry-After` before proving recovery in the next window. Zero Runner delay is still required for the preceding burst.

The extra bucket folders deliberately use a one-request capacity and five-second period. A token bucket with five tokens per 20 seconds refills one token every four seconds, so it cannot be treated as the same test as a sliding window. Leaky Bucket admits immediately while its bucket has room, then drains at the configured rate. It accepts the full configured burst without putting gateway requests to sleep. The capacity-one example tests admission and recovery; it does not measure output pacing or throughput.

These are functional tests of the gateway's decisions. They do not measure production throughput or establish a safe production quota.

## If a check fails

- **Connection refused:** start the local services with the launcher. Native defaults are backend `8080`, frontend `4200`, and demo upstream `9099`.
- **401 during login:** check the selected environment's Admin credentials. Changing bootstrap settings does not change an existing account's password.
- **401/403 on a gateway call:** rerun Setup and use its generated client secret. Do not use the Admin token as `X-API-Key`.
- **502/503 or an unexpected upstream response:** confirm the fictional upstream and backend upstream-token settings work, then rerun the policy request and test folder. Admitted requests can consume quota even when upstream forwarding fails.
- **Sixth call returns 200:** rerun that folder from its policy request with one iteration and zero delay; do not pause while sending its numbered burst.
- **The website event list does not change:** click **Refresh**. Kafka is optional for this demonstration because the gateway records events in the application database first.

For Docker, set `baseUrl` to the exposed gateway/backend address and `upstreamUrl` to `http://upstream:9099/echo`, which is reachable from the backend container. The launcher configures the native instance; it does not start a Docker stack.

Postman references: [environment variables](https://learning.postman.com/latest-v-12/docs/use/send-requests/variables/environment-variables), [request scripts](https://learning.postman.com/docs/tests-and-scripts/write-scripts/intro-to-scripts/), and [collection run workflows](https://learning.postman.com/docs/tests-and-scripts/running-collections/building-workflows/).
