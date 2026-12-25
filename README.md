# PowerConnect APIM · Rate limiting demo

## Postman demonstration

On Windows, double-click `START_POSTMAN_TESTS.cmd` to start the local services and open Postman. Import `postman/PowerConnect-Rate-Limiting.postman_collection.json` and the generated `.tools/postman/PowerConnect.desktop.postman_environment.json`, then select that environment. Run the collection to show accepted requests, HTTP 429, independent client quotas and recovery for all four algorithms. See [the Postman walkthrough](docs/POSTMAN_RATE_LIMITING.md) for the short manager demonstration and screenshots. To verify from a terminal, run `node scripts/run-postman-tests.cjs` after startup.

## Start with Docker

The API catalogue now includes the 39 operations from the supplied HPS Batch 07
workbook. See [Excel catalogue imports](docs/API_CATALOGUE_IMPORT.md) for the
column mapping, reusable import commands and PowerCARD version filtering.

Extract the archive, open a terminal beside compose.yml and run `python scripts/compose.py up --build --wait` (or `make up`; use `python3` on Linux). The wrapper imports only mail settings from ignored `.env.local`; Docker database/network settings remain in `.env`. The first build downloads Java and Node dependencies. Open http://localhost:4200 after the backend finishes starting. Use `python scripts/compose.py logs backend` to check startup. Use APIM_ADMIN_EMAIL and APIM_ADMIN_PASSWORD from the included root .env to sign in.

1. Open API catalogue, choose **View versions** on Sandbox Echo, then **View API** on v1 to see its routing and documentation. Service cards support search, version/status filters and pagination; editing opens in a dialog.
2. Run `python scripts/demo-check.py --compose` from the project root to exercise the existing gateway and rate-policy APIs. The script creates fictional test records, verifies forwarding and key rotation, and checks HTTP 429 behavior. It does not require an issuance screen in the workspace.
3. Open Gateway events to inspect outcomes, including RATE_LIMIT_EXCEEDED. Client applications and API tooling send gateway requests; the workspace no longer contains an API-key issuance page, gateway tester or rate-policy editor.
4. Stop with `make down` or `python scripts/compose.py down`. The named volume retains the development database, counters and configuration.

Old `/keys` bookmarks follow the standard unknown-route redirect to Overview. Existing gateway client-key authentication, API-version permissions, rate policies and events remain available through the backend APIs. Upstream HPS service tokens are configured separately on the backend. See [the API reference](docs/API.md) and [installation guide](docs/INSTALLATION.md).

Quota scope is one client key and API version across all paths in that version. Policies and admission state share the application database. Row locks serialize decisions for each budget. The [rate-limiting implementation guide](docs/RATE_LIMITING.md) explains the four algorithm classes, variables and improvements over the reference source. Kafka carries request events separately. This demo uses one backend, H2 and a fictional upstream. Oracle and real HPS token integration require the target environment.

## Database and local mail

Docker Compose loads the included root .env. On first launch H2 creates /app/data/apim.mv.db and Flyway applies V1 through V6. The application seeds the Super Admin and Sandbox Echo v1. The named volume apim-configured-data survives ordinary restarts. This package uses a new volume so its generated credentials do not conflict with older demo databases. Keep the .env with this instance. A subsequent edit to the bootstrap password does not reset an existing account.

Open http://localhost:4200/api/health to check database connectivity. File mode generates development messages without delivering email; retrieve them with `docker compose cp backend:/app/data/mail ./demo-mail`. For real delivery, set `APIM_MAIL_DELIVERY=smtp` plus `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`, and a permitted `MAIL_FROM` locally. SMTP works with the dev database. The UI distinguishes local generation from SMTP acceptance; only the recipient can confirm inbox delivery. See [installation](docs/INSTALLATION.md) for native `.env.local` loading and the one-recipient test script.

Upstream bearer credentials are separate from Admin login JWTs and APIM client keys. Configure `APIM_UPSTREAM_AUTH_MODE=bearer`, an exact `APIM_UPSTREAM_AUTH_ORIGIN`, and `APIM_UPSTREAM_TOKEN` locally. The gateway strips caller credentials before adding its service token and never sends an API key upstream. The HPS token acquisition contract is not included; the bundled token-aware echo server is a mock, not the real HPS test service.

Run `python scripts/demo-check.py --compose` after startup for an HTTP smoke test. It creates fictional test records, exercises key rotation, forwarding and HTTP 429, and writes docs/demo-results.json. The sample settings under backend/.env.example are for a separate Oracle deployment.

## Verification

Run `make check` with Maven, JDK and Node installed for backend integration tests and the frontend production build. GatewayIntegrationTest includes concurrent admissions, independent keys and rotation. For the historical Sprint 1–4 setup and architecture, see the notes below.

# PowerConnect APIM — Sprints 1–4

Spring Boot 3.5 / Java 17+ backend, Angular 21 frontend, one relational database and optional Kafka.

## Included

- JWT login/logout/refresh and recovery, protected sessions, BCrypt and login lockout.
- Exactly ADMIN and SUPER_ADMIN. Both operate APIs and keys. Only SUPER_ADMIN creates, edits, disables, reactivates and deletes ADMIN accounts. No public registration.
- Private Admin password setup, expiry and one-time tokens. Initial Super Admin configured at installation.
- API catalogue, versions, enable/disable, guarded deletion, inline OpenAPI JSON and legacy DDL service-unit mapping.
- Client application labels, one-time key display, SHA-256 key storage, explicit version permissions, expiry, atomic rotation and revocation.
- Gateway method/path/query/body forwarding, bounded timeouts, permitted upstream origins and masked request events.
- Transactional database outbox, optional Kafka relay and initial deduplicating consumer. Pending events survive broker unavailability.

Start with [docs/INSTALLATION.md](docs/INSTALLATION.md). Rehearse with [docs/DEMO.md](docs/DEMO.md). See [docs/README_SOURCES.md](docs/README_SOURCES.md) for how the references were used and the database adaptation.

The four rate-limiting algorithms are implemented. Allow/block enforcement, request contract validation, full analytics and alerts are scheduled after Sprint 4. The local upstream is fictional. Connecting to real HPS services requires their URLs, network access and any upstream authentication agreement.
