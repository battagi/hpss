# HTTP API

All administration endpoints require Bearer JWT. Catalogue, keys and events accept ADMIN and SUPER_ADMIN. Only `/api/admin/accounts` accepts SUPER_ADMIN. No public signup endpoint exists.

| Method | Path | Purpose |
|---|---|---|
| POST | /api/auth/login | Email/password login |
| POST | /api/auth/refresh | Rotate HttpOnly refresh cookie |
| POST | /api/auth/logout | Revoke current session |
| GET | /api/auth/me | Current identity |
| POST | /api/auth/forgot-password | Generic recovery response |
| POST | /api/auth/reset-password | One-time password setup/reset |
| GET, POST | /api/admin/accounts | List Admins / invite Admin |
| PATCH, DELETE | /api/admin/accounts/{id} | Rename / delete Admin and revoke owned keys |
| POST | /api/admin/accounts/{id}/{disable,reactivate,invite} | Access / resend setup |
| GET, POST | /api/catalog | List / register API |
| PUT, DELETE | /api/catalog/{id} | Update / guarded deletion |
| GET, POST | /api/catalog/{id}/versions | List / add version |
| PUT, DELETE | /api/catalog/{id}/versions/{version} | Update / guarded deletion |
| GET, POST | /api/keys | List metadata / issue secret once |
| POST | /api/keys/{id}/{rotate,revoke} | Rotate / revoke key |
| GET | /api/rate-policies | List configured client-key/version rate policies |
| PUT, DELETE | /api/rate-policies/{keyId}/{versionId} | Save/reset a rate policy or remove its limit |
| GET | /api/events | Latest 100 masked outcomes |
| GET | /api/events/pipeline | Pending/published/consumed counts |
| GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS | /gateway/{versionId}/** | Authenticate the APIM client key; forward with separately configured upstream token |

API creation: `{ "name":"Payment Sandbox", "description":"Local fictional upstream", "enabled":true }`.

Version creation: `{ "label":"v1", "upstreamUrl":"http://localhost:9099/echo", "enabled":true, "timeoutMs":1000, "openapiDocument":null }`.

Key creation: `{ "label":"Demo key", "applicationName":"Presentation client", "ownerId":"<active-account-id>", "expiresAt":"<future-ISO-timestamp>", "versionIds":["<version-id>"] }`. The response includes `secret` once. Key list responses omit it. The website defaults ownerId to the signed-in Admin.

Rate policy: `{ "algorithm":"SLIDING_WINDOW_LOG", "quota":5, "seconds":20 }`. Supported algorithms are `FIXED_WINDOW`, `SLIDING_WINDOW_LOG`, `TOKEN_BUCKET` and `LEAKY_BUCKET`; quota is 1–200 and period is 1–86400 seconds. Saving resets that key/version's budget. Excess gateway requests return HTTP 429, an empty body, a positive whole-second `Retry-After`, and `Cache-Control: no-store`; events record `RATE_LIMIT_EXCEEDED`. Invalid stored rate state or unavailable admission storage returns HTTP 503 `RATE_LIMIT_UNAVAILABLE`. See [the implementation guide](RATE_LIMITING.md) for the classes, state variables and algorithm differences.

Gateway callers use `X-API-Key` for APIM permissions/rate policies. The outgoing request contains no API key or Admin login JWT. When `APIM_UPSTREAM_AUTH_MODE=bearer` is configured, the backend supplies its origin-bound service token as `Authorization: Bearer <service-token>`. See INSTALLATION.md for configuration and the currently missing HPS acquisition specification.

Successful Admin creation and setup resend return `X-APIM-Mail-Delivery: FILE` (generated locally) or `SMTP_ACCEPTED` (accepted by the configured SMTP server). Neither status confirms inbox delivery. Resending within one minute returns `429 SETUP_EMAIL_RATE_LIMITED`. Missing SMTP settings return `503 MAIL_NOT_CONFIGURED`, naming only required environment variables; delivery failures return `503 MAIL_UNAVAILABLE` without provider exceptions or message contents.

Events use contracts/request-event.v1.schema.json. callerId is the opaque API-key record ID, which maps to client application_name. Unknown routes and invalid keys use null caller/version fields as applicable. No request bodies or raw request headers enter events. The consumer stores each event ID once. Advanced Kafka recovery/aggregation belongs to later monitoring work.
