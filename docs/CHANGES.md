# Changes from the supplied Sprint 1–3 project

- Removed public registration, email verification and account approval endpoints/screens. Exactly ADMIN and SUPER_ADMIN remain in the active role catalogue.
- Super Admin privately invites Admins, updates their names, disables/reactivates accounts, resends setup invitations and deletes Admins. Deletion revokes their API keys and transfers the retained metadata to the acting Super Admin. Protected Super Admin accounts cannot be changed here.
- Added API/version administration and guarded deletion. Added optional supplied OpenAPI JSON and bounded routing timeouts.
- Integrated portable legacy Oracle DDL with retained constraints. Corrected a stale blacklist foreign key to a missing API table. New API versions maintain a linked API_M_SERVICE_UNITS record.
- Added client application mapping, explicit per-version API key permissions, expiry, one-time secret display, hashing, atomic rotation and revocation.
- Added gateway forwarding with pooled HTTP client, explicit upstream-origin configuration, no redirect following, credential/header stripping and 4 MiB request/response bounds.
- Added masked outcome capture, durable transactional outbox, Kafka producer/initial consumer and event-ID deduplication. Added an event/pipeline screen and gateway request demo form.
- Standardized Java/TypeScript formatting and retained constructor injection, validated DTOs, parameterized SQL and transactional mutations.
- Added 16 backend integration tests, nine reproducible local HTTP demo scenarios, updated installation/API/architecture/source notes and the Sprint 4 guide.

Refer to VALIDATION.md for executed checks and limitations. Future rate-limit, access-policy, advanced validation, analytics and alert features remain in their scheduled sprints.
