# Validation — 11 December 2026

- 25 backend tests passed, with zero failures, errors or skips: 10 gateway, 9 identity/account, 1 embedded Kafka pipeline, 3 SMTP integration and 2 mail unit tests. Tests use isolated in-memory databases, a token-enforcing HTTP mock, and an in-memory local SMTP capture server. No external email is sent by the test suite.
- Backend runnable package and Angular production build passed. Browser login, database-backed overview, catalogue navigation and return to overview passed without unexpected network failures. The password-setup page opened at the configured frontend address, rendered its form and removed a synthetic token fragment without submitting or consuming the recipient's actual token.
- The restarted local gateway passed 11 smoke checks. Its fictional upstream required the configured bearer token, reported `tokenAccepted=true` and `apiKeyReceived=false`, and never echoed the credential. Tests also verify that an Admin login JWT and cookies do not become outgoing upstream credentials. APIM client keys remain required on the client-to-gateway leg.
- The authorized live email test used only ayoubbattagi2@gmail.com and the existing account's setup resend endpoint. It returned HTTP 503 `MAIL_NOT_CONFIGURED`, naming `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`, and `MAIL_FROM`. The account was preserved and the failed transaction did not replace its previous invitation. No live message was generated or accepted by a real SMTP provider; inbox delivery is unconfirmed.
- Local SMTP tests verified app generation and protocol acceptance, the frontend address http://localhost:4200, single-use setup tokens, 30-minute expiry, resend invalidation, and account/token preservation on SMTP rejection.
- Configured secret values were absent from source files and captured logs. Tokens and `.env.local` remain in ignored local configuration. See integration-validation.json for the machine-readable results and INTEGRATION_FIXES.md for the file list.

The repository has no real HPS token-acquisition/header specification or test credentials. Bearer transport was verified against mocks, not HPS. This does not certify an undocumented HPS authentication protocol. Real email remains blocked until SMTP credentials are configured locally. Compose YAML and environment mappings were inspected/parsed; Docker is unavailable here, so the Compose stack was not executed.

## Historical validation — 5 November 2026

## Executed

- Backend: 16 integration tests pass with no failures or skips: 9 identity/account, 6 catalogue/key/gateway and 1 embedded Kafka pipeline test.
- Flyway V1–V4 starts from an empty H2 database in Oracle compatibility mode.
- Gateway test upstream confirms method/path/body and strips credentials. Tests cover key permission/expiry/rotation/revocation, API disable, timeout, guarded deletion and legacy service-unit mapping.
- Kafka test uses a real embedded broker: committed outbox is published and consumed, then repeated event consumption leaves one durable consumed ID.
- Running local application smoke: 9 HTTP scenarios pass against the fictional Python upstream. GET path/query and POST JSON survive forwarding. Key rotation/revocation, timeout, disabled API and guarded deletion produce expected statuses. See demo-results.json.
- Angular production build passes after the UI changes.
- Oracle Maven profile builds. A real Oracle database was not provided, so Oracle runtime compatibility is not certified.

## Reproduction

Stop the local demo upstream before `mvn test`: gateway integration tests bind localhost:9099. Use scripts/check.sh or check.ps1 for backend tests and frontend build. With backend and the Python upstream running, `python scripts/demo-check.py` creates unique fictional demo records and repeats the nine HTTP scenarios. The demo script uses explicit dev bootstrap credentials and is for local development only.

## Practical limits

Browser preview was unavailable in this execution environment. Frontend compilation passed, but visual/browser interaction checks remain to be performed on the target machine. The PowerPoint supplies editable UML, recorded API responses and a live demo walkthrough rather than application screenshots.

Real HPS APIs, SMTP delivery outside dev, Oracle runtime, reverse-proxy/TLS deployment and production load have not been tested. This is Sprint 4 delivery, not full monitoring or protection completion. No throughput benchmark is claimed. Kafka outage leaves events pending by design. Multi-instance relay may redeliver, with deduplication in the consumer. Future monitoring work includes broader recovery and aggregation.
