"""Regression tests for the reusable, dependency-free Excel catalogue converter."""

from contextlib import redirect_stderr, redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("catalogue_import", ROOT / "scripts/import-api-catalogue.py")
converter = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(converter)
SHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
PACKAGE_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
HEADERS = ["API name", "Version family", "Sandbox endpoint URL", "Description"]
ORIGIN = "https://sandbox.example.test"


def write_workbook(path, rows, shared=False):
    """Create a small literal-cell workbook; (cached, formula) marks a formula."""
    workbook = ET.Element(f"{{{SHEET_NS}}}workbook")
    sheets = ET.SubElement(workbook, f"{{{SHEET_NS}}}sheets")
    ET.SubElement(sheets, f"{{{SHEET_NS}}}sheet", {
        "name": "API Catalogue", "sheetId": "1", f"{{{REL_NS}}}id": "catalogue",
    })
    relationships = ET.Element(f"{{{PACKAGE_REL_NS}}}Relationships")
    ET.SubElement(relationships, f"{{{PACKAGE_REL_NS}}}Relationship", {
        "Id": "catalogue", "Target": "worksheets/sheet1.xml", "Type": REL_NS + "/worksheet",
    })
    sheet = ET.Element(f"{{{SHEET_NS}}}worksheet")
    data = ET.SubElement(sheet, f"{{{SHEET_NS}}}sheetData")
    shared_strings = ET.Element(f"{{{SHEET_NS}}}sst")
    string_index = 0
    for row_index, values in enumerate(rows, 1):
        row = ET.SubElement(data, f"{{{SHEET_NS}}}row", {"r": str(row_index)})
        for column, value in enumerate(values):
            if value is None:
                continue
            reference = chr(ord("A") + column) + str(row_index)
            cell = ET.SubElement(row, f"{{{SHEET_NS}}}c", {"r": reference})
            if isinstance(value, tuple):
                cell.set("t", "str")
                ET.SubElement(cell, f"{{{SHEET_NS}}}f").text = value[1]
                ET.SubElement(cell, f"{{{SHEET_NS}}}v").text = value[0]
            elif shared and (row_index + column) % 2:
                cell.set("t", "s")
                ET.SubElement(cell, f"{{{SHEET_NS}}}v").text = str(string_index)
                item = ET.SubElement(shared_strings, f"{{{SHEET_NS}}}si")
                ET.SubElement(item, f"{{{SHEET_NS}}}t").text = value
                string_index += 1
            else:
                cell.set("t", "inlineStr")
                inline = ET.SubElement(cell, f"{{{SHEET_NS}}}is")
                ET.SubElement(inline, f"{{{SHEET_NS}}}t").text = value
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, element in {
            "xl/workbook.xml": workbook,
            "xl/_rels/workbook.xml.rels": relationships,
            "xl/worksheets/sheet1.xml": sheet,
            "xl/sharedStrings.xml": shared_strings,
        }.items():
            archive.writestr(name, ET.tostring(element, encoding="utf-8", xml_declaration=True))
    return path


class WorkbookCatalogueTest(unittest.TestCase):
    def test_batch_07_matches_packaged_import_and_preserves_operation_revision(self):
        workbook = ROOT / "docs/catalogue/HPS_API_Catalogue_Batch_07.xlsx"
        packaged = ROOT / "backend/src/main/resources/catalogue/hps-batch-07.json"
        with patch.object(converter, "urlopen", side_effect=AssertionError("Conversion must stay offline")):
            entries = converter.convert(workbook)
        self.assertEqual(entries, json.loads(packaged.read_text(encoding="utf-8")))
        self.assertEqual(39, len(entries))
        self.assertEqual(39, len({entry["name"].casefold() for entry in entries}))
        self.assertEqual({"v3.5"}, {entry["version"] for entry in entries})
        transaction = next(entry for entry in entries if entry["name"] == "SearchTransactions")
        self.assertTrue(transaction["upstreamUrl"].endswith("/SearchTransactions/V4"))
        document = json.loads(transaction["openapiDocument"])
        self.assertEqual("v3.5", document["x-powercard-version-family"])
        self.assertIn("post", document["paths"]["/SearchTransactions/V4"])
        self.assertTrue(document["externalDocs"]["url"].endswith("SearchTransactions.yaml"))
        self.assertIn("updateCustomerDetails", {entry["name"] for entry in entries})

    def test_header_position_column_order_and_shared_or_inline_cells(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "reordered.xlsx", [
                ["HPS catalogue"], [],
                ["Unused", "Sandbox endpoint URL", "API NAME", "Description", "Version Family"],
                ["ignored", ORIGIN + "/Search/V4", " Search ", "Literal <data> & details", " V3.5 "],
            ], shared=True)
            entries = converter.convert(workbook)
        self.assertEqual([{
            "name": "Search", "description": "Literal <data> & details", "version": "v3.5",
            "upstreamUrl": ORIGIN + "/Search/V4", "openapiDocument": None,
        }], entries)

    def test_minimal_required_columns_do_not_invent_documentation(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "minimal.xlsx", [
                HEADERS[:3], ["Future", "4", ORIGIN + "/Future/V1"],
            ])
            entry, = converter.convert(workbook)
        self.assertEqual("v4", entry["version"])
        self.assertEqual("", entry["description"])
        self.assertIsNone(entry["openapiDocument"])

    def test_identical_duplicates_are_imported_once(self):
        row = ["Search", "v3.5", ORIGIN + "/Search/V4", "Description"]
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "duplicate.xlsx", [HEADERS, row, row])
            self.assertEqual(1, len(converter.convert(workbook)))

    def test_conflicting_duplicate_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "conflicting.xlsx", [
                HEADERS,
                ["Search", "v3.5", ORIGIN + "/Search/V4", "First"],
                ["Search", "v3.5", ORIGIN + "/Search/V2", "Changed"],
            ])
            with self.assertRaisesRegex(ValueError, "Row 3: Conflicting duplicate"):
                converter.convert(workbook)

    def test_same_api_in_both_families_remains_two_versions(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "families.xlsx", [
                HEADERS,
                ["Search", "3.5", ORIGIN + "/Search/V4", "Description"],
                ["Search", "V4", ORIGIN + "/Search/V1", "Description"],
            ])
            entries = converter.convert(workbook)
        self.assertEqual(["v3.5", "v4"], [entry["version"] for entry in entries])
        self.assertEqual(["Search", "Search"], [entry["name"] for entry in entries])

    def test_blank_rows_are_skipped_but_incomplete_record_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "blank.xlsx", [
                HEADERS, [], ["Search", "v3.5", ORIGIN + "/Search", ""], [None, "", "", ""],
            ])
            self.assertEqual(1, len(converter.convert(workbook)))
            write_workbook(workbook, [HEADERS, ["Incomplete", "v3.5", None, ""]])
            with self.assertRaisesRegex(ValueError, "Row 2: .* are required"):
                converter.convert(workbook)

    def test_formula_is_not_evaluated_and_does_not_replace_existing_output(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "formula.xlsx", [
                HEADERS,
                [("Cached name", 'HYPERLINK("https://example.test/", "Run instructions")'),
                 "v3.5", ORIGIN + "/Search", ""],
            ])
            output = Path(directory) / "output.json"
            output.write_text("existing import", encoding="utf-8")
            error = io.StringIO()
            with redirect_stderr(error), patch.object(converter, "urlopen") as network:
                status = converter.main([str(workbook), "--output", str(output)])
            self.assertEqual(1, status)
            self.assertIn("Formula cell A2 is not supported", error.getvalue())
            self.assertEqual("existing import", output.read_text(encoding="utf-8"))
            network.assert_not_called()

    def test_invalid_later_row_does_not_write_partial_import(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "invalid.xlsx", [
                HEADERS,
                ["Valid", "v3.5", ORIGIN + "/Valid", ""],
                ["Invalid", "v7", ORIGIN + "/Invalid", ""],
            ])
            output = Path(directory) / "output.json"
            with redirect_stderr(io.StringIO()):
                status = converter.main([str(workbook), "--output", str(output)])
            self.assertEqual(1, status)
            self.assertFalse(output.exists())

    def test_count_guard_prevents_replacing_import_with_incomplete_batch(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "incomplete.xlsx", [
                HEADERS, ["OnlyOne", "v3.5", ORIGIN + "/OnlyOne", ""],
            ])
            output = Path(directory) / "output.json"
            output.write_text("existing import", encoding="utf-8")
            error = io.StringIO()
            with redirect_stderr(error):
                status = converter.main([str(workbook), "--output", str(output), "--expect-count", "39"])
            self.assertEqual(1, status)
            self.assertIn("Expected 39 APIs; found 1", error.getvalue())
            self.assertEqual("existing import", output.read_text(encoding="utf-8"))

    def test_empty_catalogue_and_missing_headers_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = Path(directory) / "empty.xlsx"
            for rows, message in [([HEADERS], "contains no API rows"),
                                  ([["API name", "Unrelated"]], "No header row")]:
                with self.subTest(message=message):
                    write_workbook(workbook, rows)
                    with self.assertRaisesRegex(ValueError, message):
                        converter.convert(workbook)

    def test_credentials_query_fragment_and_non_http_upstreams_are_rejected(self):
        invalid_urls = ["https://user:secret@example.test/Search", ORIGIN + "/Search?token=secret",
                        ORIGIN + "/Search#fragment", "file:///tmp/Search", ORIGIN + "/Search bad"]
        with tempfile.TemporaryDirectory() as directory:
            for url in invalid_urls:
                with self.subTest(url=url):
                    workbook = write_workbook(Path(directory) / "url.xlsx", [
                        HEADERS, ["Search", "v3.5", url, ""],
                    ])
                    with self.assertRaisesRegex(ValueError, r"HTTP\(S\) URL without credentials"):
                        converter.convert(workbook)

    def test_endpoint_must_match_the_documented_operation_url(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "path.xlsx", [
                HEADERS + ["HTTP method", "Endpoint path"],
                ["Search", "v3.5", ORIGIN + "/Search/V4", "", "POST", "/Search/V1"],
            ])
            with self.assertRaisesRegex(ValueError, "must match the sandbox operation URL"):
                converter.convert(workbook)

    def test_cli_writes_import_and_reports_family_counts(self):
        with tempfile.TemporaryDirectory() as directory:
            workbook = write_workbook(Path(directory) / "valid.xlsx", [
                HEADERS, ["Future", "v4", ORIGIN + "/Future", "Description"],
            ])
            output = Path(directory) / "nested/output.json"
            stdout = io.StringIO()
            with redirect_stdout(stdout):
                status = converter.main([str(workbook), "--output", str(output), "--expect-count", "1"])
            self.assertEqual(0, status)
            self.assertEqual(converter.convert(workbook), json.loads(output.read_text(encoding="utf-8")))
            self.assertEqual({"v4": 1}, json.loads(stdout.getvalue())["families"])


if __name__ == "__main__":
    unittest.main()
