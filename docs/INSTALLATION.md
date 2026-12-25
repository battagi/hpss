# Installation

## Prerequisites

JDK 17 or 21 (a JDK, not just a JRE), Maven 3.9+, Node.js 22.12+ or 24, npm and Python 3 for the fictional demo upstream. Docker is optional for Kafka. Java 21 and Node 24 were used for validation.

## Local demo

Run in three terminals from the extracted project root:

1. `python scripts/demo-upstream.py`
2. `cd backend` then `mvn spring-boot:run`
3. `cd frontend` then `npm ci` and `npm start`

Open http://localhost:4200. Local dev Super Admin: `admin@powerconnect.local` / `LocalDemo!2026`. These are explicit development defaults only. Change them via APIM_ADMIN_EMAIL and APIM_ADMIN_PASSWORD before the first startup if desired. The initial account is created once. Changing bootstrap variables does not change an existing account's password.

Dev database: backend/data/apim. By default, dev email messages are saved to backend/data/mail/*.eml. This generates a local message; it does not deliver email. Link expiry is 30 minutes, tokens are hashed in the database and single-use, and a successful resend invalidates the previous link. Invitations can be resent from Accounts once per minute. Do not commit data, credentials, key files or mail.

### Real password-setup email

Mail transport is independent of the database/Spring profile. Set `APIM_MAIL_DELIVERY=smtp` to use SMTP, including under `dev`; `file` explicitly selects local capture. SMTP mode never falls back to a file. Previously, `dev` unconditionally captured messages and SMTP settings existed only in the Oracle profile.

For native Windows startup, copy `.env.local.example` to the ignored root `.env.local` if it does not exist. Set `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`, and `MAIL_FROM` locally. `MAIL_FROM` must be an address the provider permits you to send from. Do not paste SMTP credentials into chat. Port 587 defaults to authentication and required STARTTLS. For a provider requiring implicit TLS on port 465, set `MAIL_PORT=465`, `MAIL_SSL_ENABLED=true`, `MAIL_STARTTLS_ENABLED=false`, and `MAIL_STARTTLS_REQUIRED=false`.

Run `powershell -NoProfile -File scripts/run-backend.ps1 -Build` from the project root, stopping the existing backend first. This launcher loads `.env.local` without printing its values and uses a system JDK/Maven or the portable copies under `.tools`. Direct `java`/`mvn` startup does not automatically load dotenv files. The native launcher uses the dev profile and its local database; it does not import the Docker-specific datasource/network settings from `.env`.

For Docker Compose, normal startup is `make up` or `python scripts/compose.py up --build --wait` (`python3` on Linux). The wrapper imports only the whitelisted `MAIL_*` fields and `APIM_MAIL_DELIVERY` from the ignored root `.env.local` into the Compose process. Docker database/network configuration remains in `.env`. The explicit mail-variable mappings in compose.yml inject those values into the backend; an interpolation `--env-file` alone does not inject every variable into a container.

For Gmail, the ignored root `.env.local` can instead hold `MAIL_HOST=smtp.gmail.com`, `MAIL_PORT=587`, `MAIL_SMTP_AUTH=true`, `MAIL_STARTTLS_ENABLED=true`, `MAIL_STARTTLS_REQUIRED=true`, and `MAIL_SSL_ENABLED=false`. Enter the same full sending Gmail address in `MAIL_USERNAME` and `MAIL_FROM`, and its Google App Password in `MAIL_PASSWORD`. Keep the App Password out of chat, logs and source control.

After saving credentials, use `make backend-recreate` or `python scripts/compose.py up -d --build --no-deps --force-recreate backend` to rebuild/recreate only the backend while retaining its volumes. Check preparation with `make mail-check` or `python scripts/compose.py --check-mail`; the output contains only field names and booleans, not credentials. SMTP startup stops before changing containers if credential fields are empty or the password is a placeholder; the error identifies the local field and line to edit. Diagnostics such as `ps`, `logs`, and `config --quiet` remain available. `python scripts/compose.py config --quiet` validates Compose without displaying resolved secrets. The wrapper normalizes Google App Password grouping whitespace only in memory, preserving the file and other settings. These commands do not send a setup message themselves. The existing PowerShell Gmail launcher remains an optional Windows alternative.

A Docker engine must be running for container recreation, either natively or inside WSL. The wrapper also finds `/snap/bin/docker` on Linux; on Windows without a Docker CLI it delegates the same checkout to WSL, where Python reads the settings locally. Set the non-secret `APIM_WSL_DISTRO` if a specific distribution is required. The native application uses `backend/data/apim`, whereas Compose uses its named database volume. Recreating only a Docker backend does not retarget the native Angular proxy or migrate existing accounts. Confirm the actual database/account and frontend route before sending a setup email; do not leave a native development server occupying the Docker frontend's laptop port. The invitation helper requires an explicit `--recipient` and `--full-name`, and `--resend-only` refuses to create a replacement account. Make one invitation/resend request, then use its SMTP acceptance status and the recipient's inbox confirmation separately.

Safe delivery failures identify the relevant settings: `MAIL_AUTHENTICATION_FAILED` names `MAIL_USERNAME`/`MAIL_PASSWORD`; `MAIL_TLS_FAILED` names TLS transport settings; `MAIL_CONNECTION_FAILED` names host/port/network access. Provider exception messages, App Passwords and setup links are not returned or logged.

Set `FRONTEND_URL` to the frontend origin the recipient can open. For this laptop's local setup, use `http://localhost:4200`. When running on another host, use its browser-accessible URL, rather than a container name. Setup links use `/reset-password` with the secret in the URL fragment; it is removed from browser history after the page reads it. Do not log or share the full link.

The Accounts screen and API response header `X-APIM-Mail-Delivery` distinguish `FILE` from `SMTP_ACCEPTED`. SMTP acceptance does not confirm inbox delivery. Missing SMTP settings return `503 MAIL_NOT_CONFIGURED`; failed creation/resend rolls back, preserving any existing account and previous valid invitation.

For the current authorized live test, run `python scripts/send-setup-test.py --compose --recipient ayoubbattagi03@gmail.com --full-name "Mehdi Battagi"` against the verified Docker frontend. The SMTP sender is separate from this recipient. The helper authenticates as Super Admin, checks the exact recipient first, creates an invitation only if absent or uses Resend when already invited, and makes at most one invitation mutation request with no automatic retries. It preserves active/disabled accounts and never prints the setup link. Use `--resend-only` to require an existing invitation; `--compose` reads Docker administration credentials from root `.env`. For a native instance, omit `--compose` and supply its verified frontend URL with `--base-url`.

## Kafka demo

From project root: `docker compose up -d kafka`. Before starting the backend, set APIM_KAFKA_ENABLED=true. PowerShell: `$env:APIM_KAFKA_ENABLED='true'`. Bash: `export APIM_KAFKA_ENABLED=true`.

Kafka defaults to localhost:9092. The relay publishes to apim.request-events.v1 and the initial consumer persists unique event IDs. Events remain pending while Kafka is disabled/offline. Refresh Gateway events to observe pending/published/consumed counts. Restart with Kafka enabled to drain pending events. This is an initial pipeline, not the later analytics dashboard.

## Real upstream configuration

Set APIM_ALLOWED_UPSTREAM_ORIGINS to an explicit comma-separated list, e.g. `https://test-api.internal:8443,http://localhost:9099`. Then configure version upstream base URLs in the catalogue. Redirects are not followed. The gateway strips incoming X-API-Key, browser cookies, Authorization and hop-by-hop headers.

For a service that accepts a provisioned bearer token, set `APIM_UPSTREAM_AUTH_MODE=bearer`, `APIM_UPSTREAM_AUTH_ORIGIN` to that service's exact origin (scheme, host and port), and `APIM_UPSTREAM_TOKEN` locally. The backend reads the service token from configuration and adds `Authorization: Bearer <service-token>` only for that origin. Missing credentials or origin mismatches fail closed. HTTPS is required except for loopback mocks. `APIM_UPSTREAM_AUTH_MODE=none` is for a public upstream; it does not forward an Admin JWT.

These credentials serve three separate purposes: Admin JWTs authorize `/api` management operations; APIM client keys authorize `/gateway` access and its per-client rate policies; the backend's upstream token authenticates the outgoing service request. APIM client keys are never sent to the upstream, and the browser never receives the configured upstream token. The workspace has no key-issuance page, gateway tester or rate-policy editor. Existing client-key permissions and rate policies remain active and can be managed through the unchanged backend APIs. Old `/keys` bookmarks follow the standard redirect to Overview, with login required for signed-out users.

The repository contains no HPS token endpoint, grant, request fields or acquisition contract. Obtain the service token using the provider's agreed procedure before configuring it; this implementation does not invent an HPS login/OAuth flow or reuse Admin JWTs. Real HPS authentication still needs the non-secret integration specification and local credentials. Verification against the bundled mock is not verification against HPS.

The fictional Python upstream can require a bearer token via `DEMO_UPSTREAM_TOKEN`. For a native loopback mock test, set it to the same randomly generated, local-only token as the backend's `APIM_UPSTREAM_TOKEN` and bind the credential origin to `http://localhost:9099`. Use only synthetic tokens for the mock. Its response reports `tokenAccepted` and `apiKeyReceived`, never the credential. Compose passes `APIM_DEMO_UPSTREAM_TOKEN` to the mock, but its default plaintext `upstream:9099` endpoint is not a loopback origin: keep auth mode `none` for that public fictional demo or provide HTTPS before enabling bearer mode in Docker. Avoid real tokens in request URLs or OpenAPI documents.

Gateway route: `/gateway/{versionId}/{suffix}?query`. Request and response limit: 4 MiB. Timeout: 100–30000 ms. Upstream base URL: at most 255 characters to match the legacy DDL. Supplied OpenAPI JSON: at most 4000 characters, stored and displayed in the version editor.

## Oracle / non-demo deployment

Use a dedicated application schema. Do not run original SYSTEM scripts. Supply APIM_DB_URL, APIM_DB_USERNAME, APIM_DB_PASSWORD, APIM_JWT_SECRET (at least 32 UTF-8 bytes), APIM_ADMIN_EMAIL, APIM_ADMIN_PASSWORD, FRONTEND_URL, MAIL_HOST, MAIL_USERNAME, MAIL_PASSWORD and MAIL_FROM. Build `mvn -Poracle clean package`, run the jar with `--spring.profiles.active=oracle`. Configure HTTPS and same-site routing of frontend and backend. Cookies are secure outside dev. Restrict port 8080 to the reverse proxy when applicable.

Flyway V1–V4 manages this project's schema. Do not enable baseline-on-migrate on an unknown existing legacy schema. Back up an existing V1–V3 database before applying V4. V4 converts former ADMIN accounts to SUPER_ADMIN, former OPERATOR/DEVELOPER to ADMIN and pending/rejected accounts to DISABLED. Review those mappings before upgrading populated data. Oracle profile compiles, but a real Oracle database was not available for runtime verification.

## Build and checks

`backend: mvn clean verify` and `frontend: npm ci && npm run build`. Or run scripts/check.ps1 on Windows / scripts/check.sh on Linux/macOS. Backend tests include an embedded Kafka broker and require free local ports. Gateway and SMTP integration tests allocate local mock ports automatically. SMTP tests capture messages in memory and never deliver external email.

No real credentials or installed dependencies are included. Install Maven/npm dependencies on the target machine.
