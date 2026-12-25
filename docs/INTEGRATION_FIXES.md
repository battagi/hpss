# Upstream authentication and setup-email fixes — 11 December 2026

## Findings and resulting behavior

The gateway previously required an APIM client key for caller permissions/rate limits and removed it before forwarding. It also stripped Authorization, leaving no upstream authentication. Server-side bearer credentials are now configured separately and injected after inbound credentials are stripped. The credential is restricted to its exact origin, requires HTTPS outside loopback mocks, and fails closed when missing, malformed or configured for another origin. An Admin login JWT is never reused upstream. APIM client keys still protect the client-to-APIM leg and are never sent upstream.

No HPS token endpoint, grant, acquisition fields or required-header specification exists in the supplied integration code/docs. The bearer adapter accepts a token provisioned through local environment configuration; it does not implement an invented HPS acquisition flow. The provider contract and local credentials are required before real HPS integration can be confirmed. Verification used a token-enforcing mock, not the HPS test service.

Setup emails failed to reach inboxes because the active dev profile unconditionally wrote local files; SMTP settings existed only in the Oracle profile. Mail transport is now explicit and independent of database profile. `APIM_MAIL_DELIVERY=smtp` uses shared SMTP configuration under dev too, with no silent local fallback. Missing configuration returns a safe error naming variables. The UI distinguishes file generation from SMTP acceptance. Setup links use the configured frontend URL and a fragment token, with a default 30-minute lifetime, hashed storage, transactional consumption and single use. Failed creation/resend preserves existing state.

## Verification and live delivery status

- 25 backend tests: 25 passed, zero failures/errors/skips. Local SMTP tests exercise the actual controller, account transaction, mail service and JavaMailSender through an SMTP capture server, including creation/resend, expiry, replay rejection and SMTP-failure rollback.
- Backend package, frontend production build and browser login/overview/catalogue navigation passed. The browser also opened the configured frontend's password-setup form and verified removal of a synthetic fragment token, without submitting a password or consuming the actual recipient's token.
- Running gateway: 11 HTTP smoke checks passed; the mock confirmed the expected bearer and absence of an outgoing API key. Admin-JWT isolation and absence of credentials from events/errors are covered by integration tests.
- The live resend for ayoubbattagi2@gmail.com returned `503 MAIL_NOT_CONFIGURED`. The existing account was preserved. This attempt generated no deliverable message, reached no real SMTP provider and cannot establish inbox delivery.
- Message generation and SMTP protocol acceptance were verified only with local capture. No test delivered external email to another recipient.
- Compose YAML and its environment mapping were checked; Docker is unavailable in this environment, so Compose runtime was not tested.

For this native run, fill `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`, and a provider-permitted `MAIL_FROM` in the ignored root `.env.local`. `APIM_MAIL_DELIVERY=smtp` is already set. Port 587 uses required STARTTLS by default. Restart the backend using `scripts/run-backend.ps1`, then run `python scripts/send-setup-test.py`. The retry targets only the authorized address and preserves existing accounts. Docker Compose uses the root `.env` instead. Never share credentials or the full setup link in chat/logs. See INSTALLATION.md for commands and alternate SMTP transport settings.

## Changed files

| Files | Change |
|---|---|
| `backend/src/main/java/com/hps/powerconnect/UpstreamCredentials.java` (new), `GatewayController.java` | Origin-bound backend bearer injection after stripping incoming credentials |
| `backend/src/main/java/com/hps/powerconnect/MailDelivery.java` | Explicit file/SMTP transport, safe configuration errors and delivery status |
| `backend/src/main/java/com/hps/powerconnect/IdentityService.java` | Frontend URL validation, configured expiry wording, resend result |
| `backend/src/main/java/com/hps/powerconnect/AccountAdministration.java`, `AdminController.java` | Honest resend throttling, safe delivery-status header after success |
| `backend/src/main/resources/application.yml`, `application-dev.yml`, `application-oracle.yml` | Shared SMTP settings and explicit mail/upstream modes |
| `backend/src/test/resources/application-test.yml` | Safe default local-file transport for ordinary tests |
| `compose.yml`, `backend/.env.example`, `.env.local.example` (new) | SMTP and upstream configuration; native settings template |
| `.gitignore` | Exclude local settings, tools, captured mail and Python bytecode |
| `frontend/src/app/features/portal/accounts.ts` | Distinguish local generation from SMTP acceptance |
| `frontend/src/app/features/portal/keys.html`, `catalog.html` | Explain APIM key versus upstream token; keep upstream credentials off the browser |
| `backend/src/test/java/com/hps/powerconnect/GatewayIntegrationTest.java` | Token-enforcing random-port mock, origin failures, Admin-JWT isolation, leakage assertions |
| `backend/src/test/java/com/hps/powerconnect/IdentityIntegrationTest.java` | Disable sensitive request dumps on failed tests |
| `backend/src/test/java/com/hps/powerconnect/MailDeliveryIntegrationTest.java` (new), `MailDeliveryTest.java` (new) | SMTP path, missing configuration, single-use/expiry/resend/rollback coverage |
| `scripts/demo-upstream.py`, `demo-check.py` | Token-aware mock, boolean-only credential verification, prevent smoke-test external email |
| `scripts/run-backend.ps1` (new) | Native dotenv loading without printing values; portable tool fallback |
| `scripts/send-setup-test.py` (new) | Super Admin creation/resend for the sole authorized test recipient |
| `README.md`, `docs/INSTALLATION.md`, `API.md`, `ARCHITECTURE.md`, `VALIDATION.md` | Configuration, credential boundaries and verification limits |
| `docs/demo-results.json`, `integration-validation.json` (new), `INTEGRATION_FIXES.md` (new) | Safe current test evidence and change report |

The ignored `.env.local` was prepared locally with empty SMTP settings and a synthetic mock credential. No real SMTP credential or HPS token was added to source. Running-process/log/browser-check artifacts remain under ignored `.tools`.
