# Project owner demonstration — approximately 20 minutes

## Preparation
Start local upstream, backend and Angular UI as described in INSTALLATION. Start Kafka if showing live publication. Use only fictional API data. Keep API secrets and invitation tokens out of screen recordings/slides. The PowerPoint includes recorded API results, editable UML and speaker notes as a fallback.

## 1. Access and roles (4 minutes)
Sign in as the development Super Admin. Show that the login page has no registration link. Open Accounts, create a fictional Admin, open the generated local email and use the one-time password setup link. Sign in as that Admin in a separate browser profile: Accounts must be unavailable, while API catalogue and Gateway events remain available. Neither role has an API-key issuance screen. Return as Super Admin, edit the Admin's name, disable/reactivate it and explain session revocation. Deleting an Admin revokes and reassigns any owned API keys to the acting Super Admin so history remains intact. Super Admin accounts cannot be managed by this screen.

## 2. Catalogue and versions (4 minutes)
Register `Payment Sandbox` with a description explicitly stating it is a local fictional upstream. Open Versions. Add v1 with http://localhost:9099/echo, enabled, timeout 1000 ms. Optionally paste a supplied OpenAPI JSON document. Show that this configuration also creates the linked legacy API_M_SERVICE_UNITS row. Edit/disable it and explain guarded deletion.

## 3. Gateway routing and upstream tokens (6 minutes)
The workspace has no key-issuance page, gateway tester or rate-policy editor. Old `/keys` bookmarks use the standard redirect to Overview. For a local gateway demonstration, run `python scripts/demo-check.py` with the native backend and fictional upstream running, or add `--compose` for Docker. The script uses the existing backend APIs and verifies GET path/query, POST JSON, client-key rotation/revocation and rate-policy decisions. With the token-aware mock configured as described in INSTALLATION, successful responses report the accepted upstream bearer token without exposing it.

Client-to-gateway API keys still enforce APIM permissions and rate limits; they are stripped before forwarding. The separate backend service token authenticates the upstream request. API tooling can continue using the endpoints in API.md. Do not display credentials in a presentation.

## 4. Failure and events (3 minutes)
Use the smoke script's timeout, disabled-API and rate-policy scenarios to demonstrate HTTP 504, 503 and 429. Open Gateway events and show status, duration and rejection reasons. Explain that bodies, key secrets, query strings and browser cookies are absent from events. Kafka enabled: published and consumed counts advance. Disabled: pending count grows durably.

## 5. Delivery and next sprints (3 minutes)
Show source structure and validation summary. State that the actual HPS upstream and Oracle instance still require integration validation. Sprint 5 adds allow/block rules. Sprint 6 focuses on the four rate limiting algorithms and concurrency/performance measurements. Avoid claiming production throughput or full analytics at Sprint 4.
