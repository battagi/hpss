# HPS APIM - API Catalogue Sprint Review

Nine slides; approximately 6-8 minutes. Speaker notes are also embedded in the PowerPoint.


## Slide 1: API Catalogue Sprint Review

Open with the outcome: this sprint made all 39 operations from the Batch 07 workbook available in the existing API Catalogue. We also delivered a reusable import process, so future files can follow the same path. The review covers catalogue completeness, duplicate prevention, version handling and protection of existing configuration. Catalogue delivery and local validation are complete. Successful live HPS business responses remain a separate validation step requiring approved sandbox access and valid request data. Batch 07 is the workbook identifier, not an inferred sprint number.


## Slide 2: All 39 workbook APIs are available

The main acceptance criterion is met: all 39 APIs from the workbook are registered and persisted in the local database. Browser checks compared the exact API names and opened the version and documentation screens for every imported operation. The repeat-import check created no extra API or version records and left the audit count unchanged. We also compared eight existing rate and access tables with the saved backup: every row matched. The business benefit is a complete catalogue and a repeatable onboarding process; no unmeasured time or cost savings are claimed.


## Slide 3: Delivered within the existing design

We followed the existing Angular frontend and Spring Boot/JDBC backend architecture rather than introducing another catalogue model. The workbook contributes the API name, description, version family and full upstream operation URL. Other useful columns enrich compact documentation metadata. The second technical-details sheet repeats the operations, so it is not imported again. The version selector supports All, v3.5 and v4 using existing catalogue endpoints. Existing API and version identifiers and configuration are preserved. No new tables, columns or schema migration were introduced for this catalogue work.


## Slide 4: One workflow for this file and future files

The import has four steps. A dependency-free Python converter reads the named columns, produces JSON, and validates the operation metadata. The backend then imports the batch in one transaction into the existing catalogue, version and legacy service tables. Startup import and an authenticated import endpoint make the same format reusable. A missing API or version is added. An existing API/version pair keeps its identity, enabled state, timeout, upstream URL and documentation. A conflicting duplicate inside a batch is rejected. Reimport is a safe way to add missing entries, not a way to overwrite administrator edits.


## Slide 5: Correct family classification, correct filtering

The workbook clearly distinguishes the PowerCARD version family from the revision embedded in an endpoint path. All 39 rows have family v3.5. SearchTransactions ends in /V4, but that is the operation revision and must not move it into the PowerCARD v4 filter. In the verified clean development environment, All shows 40 records because the existing Sandbox Echo was preserved. The v3.5 filter shows the exact 39 workbook operations. The v4 filter is available and correctly empty for this workbook; automated frontend tests also cover future v4 entries.


## Slide 6: Verified in the actual catalogue

This is the actual catalogue screenshot from the Chrome verification, not a mockup. The version selector is set to v3.5 and displays 39 of 40 APIs, with the remaining record being the preserved Sandbox Echo. Browser automation checked the exact workbook API names, switched between All, v3.5 and v4, and opened the version and documentation editor for every one of the 39 imported operations. It found no runtime exceptions, unexpected network failures, duplicate rows or catalogue error alerts. The browser check was read-only and did not change configuration.


## Slide 7: Builds and all 132 automated tests passed

The backend compiled and packaged successfully and all 114 backend tests passed with no failures, errors or skipped tests. This includes the existing rate limiting tests and new import coverage. All four Angular catalogue tests and all fourteen converter tests passed, and the frontend production build succeeded. The total is 132 automated tests, covering different test layers; they are not all integration tests. A local mock specifically verified an imported full-operation URL invoked as POST /gateway/<version ID>, with no extra path suffix, preserving the method, body, query and configured upstream authentication. This does not establish successful live HPS business responses.


## Slide 8: Existing configuration remained protected

The importer intentionally adds missing API/version pairs and preserves existing administrator configuration. Repeat import does not overwrite identity, enablement, upstream URLs, timeouts or documentation. It also does not add audit events for skipped existing entries. We introduced no new schema migration or rate limiting code changes. Normal startup did apply the project's existing pending V6 migration; it matched zero prior token-bucket rows. A read-only comparison of the saved database against the pre-import backup confirmed identical contents across eight rate and access tables, including key permissions, usage policies, access rules and the legacy rate/access tables.


## Slide 9: Catalogue delivery complete. Live validation next.

Close by distinguishing delivered scope from the next dependency. The complete catalogue, reusable import, duplicate prevention, version filtering and local verification are delivered. We have not called the HPS business operations because sandbox credentials and valid request payloads were not supplied. The next step is to configure approved upstream access, prepare valid test payloads, and validate live business responses in a controlled sandbox. The proposed management decision is to accept the catalogue deliverable and arrange that access and test data. This is not a production-readiness or release approval claim.


## Evidence

- docs/API_CATALOGUE_VALIDATION.md

- docs/API_CATALOGUE_IMPORT.md

- .tools/catalogue-check.json and .tools/catalogue-check.png

- .tools/catalogue-api-check.json and .tools/catalogue-database-check.json
