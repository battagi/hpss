"""Convert an HPS XLSX catalogue to the existing APIM catalogue import format.

Uses only Python's standard library. Workbook contents are data: formulas are
never evaluated, external links are never fetched, and macros are never run.
"""

import argparse
from collections import Counter
import json
import os
from pathlib import Path
import posixpath
import re
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET
import zipfile


NS = {"s": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
REQUIRED = {"api name", "version family", "sandbox endpoint url"}


def cell_text(cell, strings):
    if cell.find("s:f", NS) is not None:
        raise ValueError(f"Formula cell {cell.get('r')} is not supported; use literal values.")
    if cell.get("t") == "e":
        raise ValueError(f"Excel error in cell {cell.get('r')}.")
    if cell.get("t") == "inlineStr":
        inline = cell.find("s:is", NS)
        return "".join(inline.itertext()).strip() if inline is not None else ""
    value = cell.find("s:v", NS)
    if value is None or value.text is None:
        return ""
    return (strings[int(value.text)] if cell.get("t") == "s" else value.text).strip()


def sheet_rows(workbook, sheet_name):
    with zipfile.ZipFile(workbook) as archive:
        # Catalogue files are small. Bound expansion before parsing ZIP members.
        if sum(entry.file_size for entry in archive.infolist()) > 32 * 1024 * 1024:
            raise ValueError("Workbook exceeds the 32 MiB uncompressed limit.")
        root = ET.fromstring(archive.read("xl/workbook.xml"))
        sheet = next((s for s in root.findall("s:sheets/s:sheet", NS)
                      if s.get("name") == sheet_name), None)
        if sheet is None:
            raise ValueError(f"Sheet {sheet_name!r} was not found.")
        relationships = ET.fromstring(archive.read("xl/_rels/workbook.xml.rels"))
        relationship = next((r for r in relationships
                             if r.get("Id") == sheet.get(f"{{{REL}}}id")), None)
        if relationship is None or relationship.get("TargetMode") == "External":
            raise ValueError("Catalogue sheet must be inside the workbook.")
        target = relationship.get("Target", "")
        member = posixpath.normpath(target.lstrip("/") if target.startswith("/")
                                   else posixpath.join("xl", target))
        if not member.startswith("xl/"):
            raise ValueError("Invalid worksheet location.")
        strings = []
        if "xl/sharedStrings.xml" in archive.namelist():
            strings = ["".join(text.text or "" for text in item.findall(".//s:t", NS))
                       for item in ET.fromstring(archive.read("xl/sharedStrings.xml"))]
        rows = ET.fromstring(archive.read(member)).findall("s:sheetData/s:row", NS)
        return [(row.get("r"), {re.sub(r"\d", "", cell.get("r", "")):
                               cell_text(cell, strings) for cell in row}) for row in rows]


def web_url(value, label, max_length=255):
    uri = urlsplit(value)
    if (not value or len(value) > max_length or uri.scheme not in ("http", "https")
            or not uri.hostname or uri.username is not None or uri.password is not None
            or (uri.port is not None and not 1 <= uri.port <= 65535)
            or "?" in value or "#" in value or "\\" in value
            or any(character.isspace() or ord(character) < 32 for character in value)):
        raise ValueError(f"{label} must be an HTTP(S) URL without credentials, query or fragment.")
    return value


def convert(workbook, sheet_name="API Catalogue"):
    rows = sheet_rows(workbook, sheet_name)
    header_index = next((index for index, (_, cells) in enumerate(rows)
                         if REQUIRED.issubset({text.casefold() for text in cells.values()})), None)
    if header_index is None:
        raise ValueError("No header row containing API name, Version family and Sandbox endpoint URL.")
    columns = {text.casefold(): column for column, text in rows[header_index][1].items() if text}
    result = {}
    for row_number, cells in rows[header_index + 1:]:
        values = {name: cells.get(column, "") for name, column in columns.items()}
        if not any(values.values()):
            continue
        try:
            if any(not values.get(name) for name in REQUIRED):
                raise ValueError("API name, Version family and Sandbox endpoint URL are required.")
            name = values["api name"]
            description = values.get("description", "")
            if len(name) > 100 or len(description) > 500:
                raise ValueError("Name must fit 100 characters and description 500 characters.")
            family = {"3.5": "v3.5", "v3.5": "v3.5", "4": "v4", "v4": "v4"}.get(
                values["version family"].casefold())
            if family is None:
                raise ValueError("Version family must be v3.5 or v4.")
            url = web_url(values["sandbox endpoint url"], "Sandbox endpoint URL")
            method = values.get("http method", "").upper()
            endpoint = values.get("endpoint path", "")
            spec = None
            if method or endpoint:
                if (method not in {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"}
                        or not endpoint.startswith("/") or endpoint.startswith("//")
                        or "?" in endpoint or "#" in endpoint or ".." in endpoint
                        or "\\" in endpoint or not urlsplit(url).path.endswith(endpoint)):
                    raise ValueError("HTTP method and endpoint path must match the sandbox operation URL.")
                operation = {"summary": description or name,
                             "responses": {"200": {"description": "Documented successful response; see source documentation for schemas."}}}
                tags = [values[key] for key in ("module", "category") if values.get(key)]
                if tags:
                    operation["tags"] = tags
                document = {"openapi": "3.0.3",
                            "info": {"title": name, "version": values.get("portal release") or family},
                            "servers": [{"url": url[:-len(endpoint)]}],
                            "paths": {endpoint: {method.lower(): operation}},
                            "x-powercard-version-family": family}
                if values.get("openapi yaml url"):
                    document["externalDocs"] = {"url": web_url(values["openapi yaml url"], "OpenAPI YAML URL", 1000)}
                spec = json.dumps(document, ensure_ascii=False, separators=(",", ":"))
                if len(spec) > 4000:
                    raise ValueError("Generated documentation exceeds the existing 4000-character limit.")
            entry = {"name": name, "description": description, "version": family,
                     "upstreamUrl": url, "openapiDocument": spec}
            key = (name.casefold(), family)
            if key in result and result[key] != entry:
                raise ValueError(f"Conflicting duplicate API/version: {name} {family}.")
            result[key] = entry
        except ValueError as failure:
            raise ValueError(f"Row {row_number}: {failure}") from failure
    if not result:
        raise ValueError("Catalogue contains no API rows.")
    return list(result.values())


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("workbook", type=Path)
    parser.add_argument("--output", required=True, type=Path, help="Write the reusable JSON import file.")
    parser.add_argument("--sheet", default="API Catalogue")
    parser.add_argument("--expect-count", type=int, help="Fail before writing if the unique operation count differs.")
    parser.add_argument("--api-url", help="Also POST to this APIM base URL, e.g. http://localhost:4200.")
    parser.add_argument("--token-env", default="APIM_IMPORT_TOKEN", help="Environment variable holding an administrator access token.")
    args = parser.parse_args(argv)
    try:
        entries = convert(args.workbook, args.sheet)
        if args.expect_count is not None and len(entries) != args.expect_count:
            raise ValueError(f"Expected {args.expect_count} APIs; found {len(entries)}.")
        payload = json.dumps(entries, ensure_ascii=False, indent=2) + "\n"
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(payload, encoding="utf-8")
        print(json.dumps({"apis": len(entries), "families": dict(Counter(e["version"] for e in entries)),
                          "output": str(args.output)}, indent=2))
        if args.api_url:
            token = os.environ.get(args.token_env, "")
            if not token:
                raise ValueError(f"Set {args.token_env} to an administrator access token before importing.")
            request = Request(args.api_url.rstrip("/") + "/api/catalog/import", payload.encode("utf-8"),
                              {"Content-Type": "application/json", "Authorization": "Bearer " + token}, method="POST")
            with urlopen(request, timeout=60) as response:
                print(json.dumps(json.load(response), indent=2))
        return 0
    except HTTPError as failure:
        print(f"Import failed: APIM returned HTTP {failure.code}.", file=sys.stderr)
    except (ValueError, OSError, KeyError, IndexError, ET.ParseError, zipfile.BadZipFile, URLError) as failure:
        print(f"Import failed: {failure}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
