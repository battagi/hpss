# API catalogue Excel import

The bundled `HPS_API_Catalogue_Batch_07.xlsx` contains 39 distinct operations, all
in PowerCARD **v3.5**, release 3.5.5. There are no PowerCARD v4 entries in this
workbook. Endpoint revisions such as `/SearchTransactions/V4` do not identify
the PowerCARD version family. `Technical Details` repeats the operations and is
not imported a second time.

The backend imports the bundled JSON at startup into the existing `api_catalog`,
`api_versions` and `API_M_SERVICE_UNITS` tables. No database migration is needed.
Existing APIs, including Sandbox Echo, remain available. A clean development
database therefore shows 40 APIs under All versions: 39 HPS APIs and Sandbox Echo.
The v3.5 filter shows all 39 HPS APIs; the v4 filter is empty until v4 APIs exist.

## Browse the catalogue

Open **API catalogue** to browse service cards, following the service → version
→ API documentation flow from the reference application. Search by name or
description, combine PowerCARD version and status filters, and use the page
controls to browse 12 services at a time. Returning from a service preserves
your filters and page.

Choose **View versions**, then **View API** to see the upstream URL,
timeout, and expandable OpenAPI endpoints. Endpoint details show the saved
parameters, request schemas, examples and response definitions when available.
**Download OpenAPI** exports the saved JSON; **External documentation** opens the
source documentation link. Missing or invalid documents have explicit messages.
The workbook import contains operation metadata; complete request and response
schemas are displayed only when they are supplied in the saved document.

**Register API**, **Edit API**, **Add version**, and **Edit version** open focused
dialogs. Changes use the existing authenticated catalogue endpoints and update
the browser after saving. **Delete** retains the existing confirmation and
backend checks for records that are in use. The catalogue supports both themes
and adapts from a service grid on desktop to one column on phones.

## Mapping

| Excel column | Existing catalogue field |
| --- | --- |
| API name | API name; identity matched after trimming, ignoring case |
| Description | API description (500 characters maximum) |
| Version family | Version label, normalized to `v3.5` or `v4` |
| Sandbox endpoint URL | Full operation upstream URL |
| HTTP method, Endpoint path | Compact OpenAPI operation metadata |
| Portal release, Module, Category, OpenAPI YAML URL | OpenAPI info, tags and source documentation link |

Documentation records describe the method and path captured in the workbook;
they do not contain complete request/response schemas. The converter never
downloads the external YAML links. Authentication credentials are not in the
workbook and are never placed in catalogue metadata.

## Import a future workbook

Python 3 is sufficient; no Excel or third-party Python package is required.
Columns are identified by their headers, independent of their position. The
required headers are `API name`, `Version family` and `Sandbox endpoint URL`.
Optional columns in the table above enrich the documentation. Select a different
sheet with `--sheet "Sheet name"` if needed.

From the project root:

```powershell
python scripts/import-api-catalogue.py "C:\path\future-catalogue.xlsx" --output "backend/data/future-catalogue.json"
```

To import immediately into a running instance, provide an administrator access
token through the `APIM_IMPORT_TOKEN` environment variable, then add
`--api-url http://localhost:4200` to that command. The script posts the generated
JSON array to authenticated `POST /api/catalog/import`. Do not commit or paste
access tokens into scripts or documentation. Existing catalogue authentication
and authorization apply.

Alternatively, set `APIM_CATALOG_IMPORT_RESOURCE` to a Spring resource location
such as `file:./data/future-catalogue.json` when starting the backend. Paths are
relative to the backend working directory; containers need the file mounted at
the selected location. Set the variable to an empty string to disable startup
import. The default is `classpath:catalogue/hps-batch-07.json`.

Imports are transactional. Identical repeats do not add APIs, versions, legacy
service rows or audit events. Matching API/version pairs retain their existing
IDs, descriptions, enabled status, timeout, upstream URL and documentation. New
versions are added under an existing API. Conflicting duplicate rows in one
batch fail validation. Use the existing catalogue editors to change an already
imported configuration; reimporting deliberately preserves those edits.

The original supplied workbook is retained at
`docs/catalogue/HPS_API_Catalogue_Batch_07.xlsx`. To regenerate the bundled data:

```powershell
python scripts/import-api-catalogue.py docs/catalogue/HPS_API_Catalogue_Batch_07.xlsx --output backend/src/main/resources/catalogue/hps-batch-07.json --expect-count 39
```

## Gateway configuration

Import registers catalogue metadata without making outbound calls or changing
the gateway origin allowlist. The gateway still validates the configured origin
on every invocation. To invoke HPS sandbox operations, explicitly include
`https://sandbox.connectapi.hps-worldwide.com` in
`APIM_ALLOWED_UPSTREAM_ORIGINS` alongside any existing required origins. Provision
the sandbox bearer token through the existing `APIM_UPSTREAM_AUTH_MODE=bearer`,
`APIM_UPSTREAM_AUTH_ORIGIN` and `APIM_UPSTREAM_TOKEN` settings. These settings are
deployment-specific; imports never change them or existing rate limits.

Use the documented HTTP method with `/gateway/<version ID>` to target the
imported full operation URL. Do not append the operation path a second time.
Catalogue registration and local gateway forwarding can be tested without
calling HPS. Successful live business responses require valid sandbox access
and request payloads from the source API documentation.
