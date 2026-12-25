# Reference decisions

- `PowerConnect_APIM_Sprints_1-3(1).zip`: application baseline, JWT session validation, BCrypt, password recovery, Angular theme and Flyway V1–V3.
- `webpublisher_UI(1).zip`: HPS logos, theme tokens and shared authentication styles. The provided UI contains merchant-specific screens and registration. Only relevant branding/styles/components were retained and APIM screens use real backend endpoints.
- `rateLimit(1).zip`: reference for constructor injection and the Controller / Service / Repository responsibilities, API version configuration and protection modules. No legacy .env, node_modules, compiled files, private configuration or HPS SSO copied. New code uses DTO validation, transaction boundaries and central error handling rather than returning raw exceptions.
- `OneDrive_2026-09-24(1).zip`: eleven Oracle DDL files found inside the nested deployment ZIP. Original scripts retained under database/legacy-original. V4 recreates the legacy table definitions without SYSTEM tablespace/owner clauses and maintains a live mapping to API_M_SERVICE_UNITS for new API versions.
- `PowerConnect_APIM_Whole_Project_UML 1 1.pptx`: two roles, Super Admin provisions Admins, private setup, JWT administration, API-key gateway and outbox design. Future policy/monitoring features remain outside Sprint 4.
- `PowerConnect_APIM_Revised_Plan (1)(3).pdf`: Sprint 4 scope and dates, 19 October–8 November 2026. The later explicit no-registration / two-role instruction overrides the plan's older registration/approval wording.

The legacy blacklist DDL also contains an extra foreign key to a missing `API` table. V4 retains the valid API_M_SERVICE_UNITS link and omits that stale duplicate reference. Other supplied foreign keys and activity checks are retained.

## Database adaptation
Use one application database. H2 in Oracle compatibility mode is for local demos/tests. The oracle profile selects Oracle, replacing H2. Original legacy DDL assumes SYSTEM and storage settings specific to the old deployment, so do not execute those archival scripts directly.

The new identity, session, key and outbox tables are extensions. Legacy API_M_USER passwords, verification tokens and legacy role data are deliberately not imported into active identities. Create Admin accounts through Super Admin invitations. Legacy allow/block/rate tables are prepared for later sprints and are not enforced by this Sprint 4 gateway.

This is a clean-schema migration path, or an upgrade from this project's V1–V3 schema. It is not an automatic upgrade of a pre-populated legacy SYSTEM schema. For an existing legacy Oracle installation, perform an agreed data migration in a separate application schema first. Oracle execution requires validation on the target instance.
