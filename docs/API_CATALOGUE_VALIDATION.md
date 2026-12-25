# API catalogue validation

Recorded 25 December 2026. See the [Excel import guide](API_CATALOGUE_IMPORT.md)
for column mapping, repeat imports and gateway configuration.

Backend compilation and Maven packaging succeeded. All **114 backend tests**
passed, with no failures, errors or skips. The Angular production build and all
**4 catalogue tests** passed. All **14 Excel converter tests** passed.

Chrome verification used the isolated local frontend on port 4300 and backend
on port 8081 with an in-memory database:

| Catalogue filter | Displayed APIs |
| --- | --- |
| All versions | 40: all 39 workbook APIs and the preserved Sandbox Echo |
| PowerCARD v3.5 | Exactly the 39 distinct workbook APIs |
| PowerCARD v4 | 0; the workbook contains no v4 APIs |

Every workbook API's Versions and Edit/docs screens opened successfully. API
names, descriptions, version families, upstream URLs and documentation matched
the converted workbook. `/SearchTransactions/V4` remained in PowerCARD v3.5;
the endpoint revision did not change its family. There were no duplicate API
rows, runtime exceptions, unexpected network failures or catalogue writes during
the browser check. The initial unauthenticated refresh returned the expected 401.

The reusable Excel-to-REST import also passed against the running local instance.
Repeating the same import preserved the entries and audit count, with no new APIs
or versions. Integration tests additionally verify retained IDs, customized
settings, legacy service mappings, duplicate handling and transaction rollback.

Import into the existing local saved database also passed: all **39 workbook
APIs were persisted**. A read-only comparison against the backup confirmed that
all rows in eight existing rate/access tables were unchanged: key permissions,
usage policies, access rules and five legacy rate/access tables. The temporary
backend used for this check was stopped afterward.

The catalogue change adds no schema migration or rate limiting source changes.
Normal startup applied the existing pending V6 migration; it matched no prior
token-bucket rows, and the eight-table comparison confirmed unchanged contents.
Existing rate limiting tests passed within the full backend suite. A local mock
verified that
`POST /gateway/<version ID>` forwards an imported full operation URL without an
added path suffix, preserving the method, body, query and configured upstream
authentication. Live HPS business calls were not tested because sandbox
credentials and valid request payloads were not supplied.

Evidence and source tests:

- [Browser report](../.tools/catalogue-check.json), [screenshot](../.tools/catalogue-check.png)
  and [local REST/import report](../.tools/catalogue-api-check.json).
- [Saved-database comparison verifier](../.tools/CatalogueDatabaseCheck.java).
- [Catalogue import integration tests](../backend/src/test/java/com/hps/powerconnect/CatalogImportIntegrationTest.java)
  and [gateway integration tests](../backend/src/test/java/com/hps/powerconnect/GatewayIntegrationTest.java).
- [Angular catalogue tests](../frontend/src/app/features/portal/catalog.spec.ts)
  and [Excel converter tests](../scripts/test_import_api_catalogue.py).
- [Rate policy integration tests](../backend/src/test/java/com/hps/powerconnect/RatePoliciesIntegrationTest.java)
  and [rate budget tests](../backend/src/test/java/com/hps/powerconnect/RateBudgetTest.java).

Files under `.tools` are local verification artifacts and may be absent from a
fresh project copy.
