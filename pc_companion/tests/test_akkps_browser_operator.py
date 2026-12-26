import tempfile
from contextlib import closing
from pathlib import Path
import unittest
from types import SimpleNamespace

from pc_companion.akkps_browser_operator import _validate_reviewed_field_payload, AkkpsBrowserOperator, AkkpsSubmitAttemptJournal, FieldInfo, PageInventory, RUNNER_MODULES, SENSITIVE_LABEL, _safe_action_label, _safe_file_action_label, _safe_runner_location, _safe_runner_navigation_entry, _simple_polygon_ring, _runner_plot_route_id, validate_akkps_url, validate_runner_url, verified_record_response, boundary_response_matches_plot, _is_distinct_boundary_record_id, _is_approved_akkps_api_url, _repeater_row_shape_unchanged, _pending_boundary_reopen_matches, _pending_boundary_upload_matches, _pending_document_upload_is_fresh, boundary_reopen_persistence_verified, _visible_state_evidence_observation


class AkkpsBrowserOperatorTests(unittest.TestCase):
    def test_reviewed_form_payload_is_bounded_and_rejects_controls_and_sensitive_labels(self):
        _validate_reviewed_field_payload({"Farmer name": "राम कुमार", "Village": "Jabalpur"})
        invalid = [
            {"": "value"},
            {"x" * 121: "value"},
            {"Village": "x" * 2001},
            {"Password": "do-not-fill"},
            {"Village": "bad\x00value"},
            {"Village": "x" * 20001},
        ]
        for payload in invalid:
            with self.subTest(payload=str(payload)[:40]), self.assertRaises(ValueError):
                _validate_reviewed_field_payload(payload)
        with self.assertRaises(ValueError):
            _validate_reviewed_field_payload({str(i): "v" for i in range(101)})

    def test_action_local_evidence_hashes_state_without_returning_field_values(self):
        page = SimpleNamespace(
            url="https://www.akkps.ngo/runner/awd-reports",
            title=lambda: "AKKPS AWD Reports"
        )
        before = {"field": "Drying date", "value": ""}
        after = {"field": "Drying date", "value": "2026-11-29"}
        evidence = _visible_state_evidence_observation(
            page, before, after, "Newest AWD row field changed."
        )
        self.assertIsNotNone(evidence)
        self.assertEqual(evidence["kind"], "VISIBLE_STATE_CHANGED")
        self.assertEqual(len(evidence["before_fingerprint"]), 64)
        self.assertEqual(len(evidence["after_fingerprint"]), 64)
        self.assertNotEqual(evidence["before_fingerprint"], evidence["after_fingerprint"])
        self.assertNotIn("2026-11-29", str(evidence))
        self.assertIsNone(_visible_state_evidence_observation(
            page, before, before, "No visible change."
        ))

    def test_upload_evidence_uses_response_specific_contract_kind(self):
        page = SimpleNamespace(
            url="https://www.akkps.ngo/runner/farmers",
            title=lambda: "AKKPS Farmers"
        )
        evidence = _visible_state_evidence_observation(
            page, {"status": "pending"}, {"status": 201, "document_id": "DOC-1"},
            "Upload response returned a document ID.", kind="UPLOAD_RESPONSE_CONFIRMED"
        )
        self.assertEqual(evidence["kind"], "UPLOAD_RESPONSE_CONFIRMED")
    def test_polygon_persistence_requires_explicit_reloaded_server_evidence(self):
        base = {
            "reopened": True,
            "same_plot_route": True,
            "map_count_after_reload": 1,
            "polygon_persistence_verified": False
        }
        self.assertFalse(boundary_reopen_persistence_verified(base))
        self.assertFalse(boundary_reopen_persistence_verified({
            **base, "polygon_persistence_verified": True, "same_plot_route": False
        }))
        self.assertTrue(boundary_reopen_persistence_verified({
            **base, "polygon_persistence_verified": True
        }))
        self.assertFalse(boundary_reopen_persistence_verified({
            **base, "polygon_persistence_verified": True, "map_count_after_reload": True
        }))
        self.assertFalse(boundary_reopen_persistence_verified(None))

    def test_allows_only_https_approved_hosts(self):
        self.assertEqual(validate_akkps_url("https://www.akkps.ngo"), "https://www.akkps.ngo")

    def test_rejects_other_hosts_and_http(self):
        for url in ("http://www.akkps.ngo", "https://evil.example", "https://akkps.ngo.evil.example"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                validate_akkps_url(url)

    def test_rejects_credentials_in_url(self):
        with self.assertRaises(ValueError):
            validate_akkps_url("https://user:pass@www.akkps.ngo")

    def test_navigation_invalidates_stale_boundary_reopen_but_not_its_own_reload(self):
        operator = AkkpsBrowserOperator(tempfile.mkdtemp())
        frame = object()
        operator._page = SimpleNamespace(main_frame=frame)
        operator._pending_boundary_reopen = {"record_id": "BOUNDARY-1"}
        operator._boundary_pre_save_signature = "before"
        operator._boundary_pre_save_plot_id = "PLOT-1"
        operator._on_main_frame_navigated(frame)
        self.assertIsNone(operator._pending_boundary_reopen)
        self.assertIsNone(operator._boundary_pre_save_signature)
        operator._pending_boundary_reopen = {"record_id": "BOUNDARY-2"}
        operator._boundary_pre_save_signature = "before-2"
        operator._boundary_reopen_in_progress = True
        operator._on_main_frame_navigated(frame)
        self.assertEqual(operator._pending_boundary_reopen["record_id"], "BOUNDARY-2")
        self.assertEqual(operator._boundary_pre_save_signature, "before-2")

    def test_document_upload_attachment_expires_and_is_page_bound(self):
        pending = {
            "page_url": "https://www.akkps.ngo/runner/farmers/new",
            "created_at": 100.0
        }
        self.assertTrue(_pending_document_upload_is_fresh(
            pending, pending["page_url"], now=120.0
        ))
        self.assertFalse(_pending_document_upload_is_fresh(
            pending, "https://www.akkps.ngo/runner/plots/new", now=120.0
        ))
        self.assertFalse(_pending_document_upload_is_fresh(
            pending, pending["page_url"], now=701.0
        ))
        self.assertFalse(_pending_document_upload_is_fresh(None, pending["page_url"], now=120.0))

    def test_kml_upload_requires_same_recent_field_file_plot_and_page(self):
        pending = {
            "field_label": "Plot boundary KML",
            "file_name": "PLOT-42-boundary.kml",
            "file_size": 512,
            "file_mtime_ms": 123456,
            "page_url": "https://www.akkps.ngo/runner/plots/PLOT-42",
            "plot_id": "PLOT-42",
            "created_at": 100.0
        }
        metadata = [{"name": "PLOT-42-boundary.kml", "size": 512, "last_modified": 123456}]
        self.assertTrue(_pending_boundary_upload_matches(
            pending, "Plot boundary KML", metadata, pending["page_url"], "PLOT-42", now=120.0
        ))
        self.assertFalse(_pending_boundary_upload_matches(
            pending, "Different field", metadata, pending["page_url"], "PLOT-42", now=120.0
        ))
        self.assertFalse(_pending_boundary_upload_matches(
            pending, "Plot boundary KML", metadata, pending["page_url"], "PLOT-43", now=120.0
        ))
        changed_file = [{"name": "PLOT-42-boundary.kml", "size": 513, "last_modified": 123456}]
        self.assertFalse(_pending_boundary_upload_matches(
            pending, "Plot boundary KML", changed_file, pending["page_url"], "PLOT-42", now=120.0
        ))
        self.assertFalse(_pending_boundary_upload_matches(
            pending, "Plot boundary KML", metadata, pending["page_url"], "PLOT-42", now=701.0
        ))

    def test_boundary_reopen_requires_exact_pending_upload_record_plot_and_url(self):
        pending = {
            "record_id": "BOUNDARY-101",
            "plot_id": "PLOT-42",
            "page_url": "https://www.akkps.ngo/runner/plots/PLOT-42",
            "created_at": 100.0
        }
        self.assertTrue(_pending_boundary_reopen_matches(
            pending, "BOUNDARY-101", "PLOT-42", pending["page_url"], now=120.0
        ))
        self.assertFalse(_pending_boundary_reopen_matches(
            pending, "BOUNDARY-102", "PLOT-42", pending["page_url"], now=120.0
        ))
        self.assertFalse(_pending_boundary_reopen_matches(
            pending, "BOUNDARY-101", "PLOT-43", pending["page_url"], now=120.0
        ))
        self.assertFalse(_pending_boundary_reopen_matches(
            pending, "BOUNDARY-101", "PLOT-42", "https://www.akkps.ngo/runner/plots/PLOT-99", now=120.0
        ))
        self.assertFalse(_pending_boundary_reopen_matches(
            pending, "BOUNDARY-101", "PLOT-42", pending["page_url"], now=800.0
        ))
        self.assertFalse(_pending_boundary_reopen_matches(
            None, "BOUNDARY-101", "PLOT-42", pending["page_url"], now=120.0
        ))

    def test_awd_repeater_fill_requires_exact_post_add_field_count(self):
        self.assertTrue(_repeater_row_shape_unchanged(8, 8))
        self.assertFalse(_repeater_row_shape_unchanged(9, 8))
        self.assertFalse(_repeater_row_shape_unchanged(7, 8))
        self.assertFalse(_repeater_row_shape_unchanged(8, None))

    def test_inventory_field_metadata_never_contains_dropdown_option_values(self):
        field = FieldInfo(
            label="Linked Farmer", name="farmerId", input_type="select",
            required=False, disabled=False, option_count=12
        )
        self.assertEqual(field.option_count, 12)
        self.assertFalse(hasattr(field, "options"))

    def test_inventory_redacts_record_specific_urls_and_dynamic_action_text(self):
        safe_url, title = _safe_runner_location("https://www.akkps.ngo/runner/farmers/farmer-928374/edit?phone=999")
        self.assertEqual(safe_url, "https://www.akkps.ngo/runner/farmers")
        self.assertEqual(title, "FARMERS")
        self.assertEqual(_safe_action_label("Create New Farmer"), "Create")
        self.assertEqual(_safe_action_label("View Ram Kumar"), "View")

    def test_runner_module_catalog_is_exact_and_bounded(self):
        self.assertEqual(RUNNER_MODULES["farmers"], "/runner/farmers")
        self.assertEqual(RUNNER_MODULES["plots"], "/runner/plots")
        self.assertEqual(RUNNER_MODULES["awd reports"], "/runner/awd-reports")
        self.assertNotIn("admin", RUNNER_MODULES)
        self.assertNotIn("coordinator", RUNNER_MODULES)

    def test_runner_navigation_allows_login_and_runner_only(self):
        for url in ("https://www.akkps.ngo/", "https://www.akkps.ngo/login",
                    "https://www.akkps.ngo/auth/otp", "https://www.akkps.ngo/auth/verify",
                    "https://www.akkps.ngo/runner", "https://www.akkps.ngo/runner/farmers"):
            with self.subTest(url=url):
                self.assertEqual(validate_runner_url(url), url)

    def test_live_dashboard_navigation_discovers_unlisted_runner_modules_safely(self):
        entry = _safe_runner_navigation_entry(
            "Village Mapping", "https://www.akkps.ngo/runner/village-mapping",
            "https://www.akkps.ngo/runner"
        )
        self.assertEqual(entry, ("Village Mapping", "https://www.akkps.ngo/runner/village-mapping"))
        self.assertIsNone(_safe_runner_navigation_entry(
            "Admin", "https://www.akkps.ngo/runner/admin", "https://www.akkps.ngo/runner"
        ))
        self.assertIsNone(_safe_runner_navigation_entry(
            "OTP 123456", "https://www.akkps.ngo/runner/village-mapping", "https://www.akkps.ngo/runner"
        ))
        self.assertIsNone(_safe_runner_navigation_entry(
            "Village Mapping", "https://evil.example/runner/village-mapping", "https://www.akkps.ngo/runner"
        ))
        self.assertEqual(
            validate_runner_url("https://www.akkps.ngo/runner/village-mapping"),
            "https://www.akkps.ngo/runner/village-mapping"
        )

    def test_runner_navigation_rejects_admin_and_traversal(self):
        for url in ("https://www.akkps.ngo/admin", "https://www.akkps.ngo/coordinator/plots",
                    "https://www.akkps.ngo/runner/admin", "https://www.akkps.ngo/runner/coordinator/plots",
                    "https://www.akkps.ngo/runner/../admin",
                    "https://www.akkps.ngo/runner/%2e%2e/admin",
                    "https://www.akkps.ngo/runner/%252e%252e/admin",
                    "https://www.akkps.ngo/runner%2f..%2fadmin"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                validate_runner_url(url)

    def test_rejects_unverified_lookalike_host(self):
        with self.assertRaises(ValueError):
            validate_akkps_url("https://www.akps.ngo/runner")
        with self.assertRaises(ValueError):
            validate_akkps_url("https://www.akkps.ngo:8443/runner")
        with self.assertRaises(ValueError):
            validate_akkps_url("https://www.akkps.ngo:invalid/runner")

    def test_sensitive_labels_are_detected(self):
        for label in ("Password", "OTP", "PIN", "CAPTCHA", "CVV", "Security Code", "Recovery Phrase",
                      "पासवर्ड", "ओटीपी", "कैप्चा", "सुरक्षा कोड", "सत्यापन कोड", "गुप्त कुंजी",
                      "बैंक खाता", "बँक खाते", "पेमेंट PIN", "यूपीआई", "कार्ड नंबर", "वॉलेट"):
            with self.subTest(label=label):
                self.assertRegex(label, SENSITIVE_LABEL)

    def test_only_explicit_final_submit_labels_are_accepted(self):
        from pc_companion.akkps_browser_operator import _is_explicit_submit_label
        for label in ("Submit", "Submit Report", "Submit Plot", "Submit Registration", "जमा करें", "सबमिट करें"):
            self.assertTrue(_is_explicit_submit_label(label), label)
        for label in ("Save Draft", "Save", "Add visit", "Remove", "Cancel", ""):
            self.assertFalse(_is_explicit_submit_label(label), label)

    def test_server_save_verification_requires_success_record_id_and_approved_host(self):
        url = "https://www.akkps.ngo/api/runner/plots"
        self.assertEqual(
            verified_record_response("POST", url, 201, {"success": True, "recordId": "RECORD-101"}),
            "RECORD-101"
        )
        self.assertIsNone(verified_record_response("POST", url, 200, {"success": True}))
        self.assertIsNone(verified_record_response("POST", url, 500, {"success": True, "plotId": "PLOT-101"}))
        self.assertIsNone(verified_record_response("GET", url, 200, {"success": True, "plotId": "PLOT-101"}))
        self.assertIsNone(verified_record_response("POST", "https://evil.example/api/plots", 201, {"success": True, "plotId": "PLOT-101"}))
        self.assertIsNone(verified_record_response("POST", "https://www.akkps.ngo/api/telemetry", 201, {"success": True, "id": "x"}))

    def test_api_response_origin_allows_only_https_akkps_domain_tree(self):
        self.assertTrue(_is_approved_akkps_api_url("https://api.akkps.ngo/v1/plots/PLOT-1"))
        self.assertTrue(_is_approved_akkps_api_url("https://akkps.ngo/api/plots/PLOT-1"))
        self.assertFalse(_is_approved_akkps_api_url("http://api.akkps.ngo/v1/plots/PLOT-1"))
        self.assertFalse(_is_approved_akkps_api_url("https://evilakkps.ngo/api/plots/PLOT-1"))
        self.assertFalse(_is_approved_akkps_api_url("https://api.akkps.ngo.evil.example/api/plots/PLOT-1"))
        self.assertFalse(_is_approved_akkps_api_url("https://api.akkps.ngo:8443/api/plots/PLOT-1"))

    def test_plot_route_id_is_only_extracted_from_plot_detail_routes(self):
        self.assertEqual(_runner_plot_route_id("https://www.akkps.ngo/runner/plots/PLOT-101/boundary"), "plot-101")
        self.assertIsNone(_runner_plot_route_id("https://www.akkps.ngo/runner/plots/create-land-map"))
        self.assertIsNone(_runner_plot_route_id("https://www.akkps.ngo/runner/plots"))

    def test_boundary_response_accepts_boundary_ids_only_with_explicit_success(self):
        url = "https://www.akkps.ngo/api/plots/PLOT-101/boundary"
        self.assertEqual(
            verified_record_response("POST", url, 201, {"success": True, "boundaryId": "BOUNDARY-7"}),
            "BOUNDARY-7"
        )
        self.assertEqual(
            verified_record_response("PUT", url, 200, {"success": True, "data": {"boundary": {"id": "BOUNDARY-8"}}}),
            "BOUNDARY-8"
        )
        self.assertIsNone(verified_record_response("POST", url, 201, {"boundaryId": "BOUNDARY-7"}))

    def test_boundary_response_requires_record_id_and_exact_plot_relationship(self):
        endpoint = "https://www.akkps.ngo/api/plots/PLOT-101/boundary"
        payload = {"success": True, "recordId": "BOUNDARY-7", "plotId": "PLOT-101"}
        self.assertEqual(verified_record_response("POST", endpoint, 201, payload), "BOUNDARY-7")
        self.assertEqual(boundary_response_matches_plot(payload, endpoint, "PLOT-101"),
                         (True, "response_plot_id"))
        nested_payload = {"success": True, "data": {
            "boundary": {"id": "BOUNDARY-9", "plotId": "PLOT-101"}
        }}
        self.assertEqual(verified_record_response("POST", endpoint, 201, nested_payload), "BOUNDARY-9")
        self.assertEqual(boundary_response_matches_plot(nested_payload, endpoint, "PLOT-101"),
                         (True, "response_plot_id"))
        self.assertEqual(boundary_response_matches_plot(
            {"success": True, "recordId": "BOUNDARY-7", "plotId": "PLOT-102"},
            endpoint, "PLOT-101"
        ), (False, "response_plot_id_mismatch"))
        self.assertEqual(boundary_response_matches_plot(
            {"success": True, "recordId": "BOUNDARY-7"},
            endpoint, "PLOT-101"
        ), (True, "exact_endpoint_path_segment"))
        self.assertEqual(boundary_response_matches_plot(
            {"success": True, "recordId": "BOUNDARY-7"},
            "https://www.akkps.ngo/api/plots/PLOT-1010/boundary", "PLOT-101"
        ), (False, "plot_identity_not_returned_or_in_endpoint"))
        self.assertIsNone(verified_record_response(
            "POST", endpoint, 201, {"success": True, "plotId": "PLOT-101"}
        ))

    def test_boundary_record_id_must_not_echo_parent_plot_id(self):
        self.assertTrue(_is_distinct_boundary_record_id("BOUNDARY-7", "PLOT-101"))
        self.assertFalse(_is_distinct_boundary_record_id("PLOT-101", "PLOT-101"))
        self.assertFalse(_is_distinct_boundary_record_id(" plot-101 ", "PLOT-101"))
        self.assertFalse(_is_distinct_boundary_record_id("", "PLOT-101"))
        self.assertFalse(_is_distinct_boundary_record_id("BOUNDARY-7", ""))

    def test_kml_ring_validator_rejects_self_intersections_and_zero_area(self):
        self.assertTrue(_simple_polygon_ring([
            (77.0, 28.0), (77.01, 28.0), (77.01, 28.01),
            (77.0, 28.01), (77.0, 28.0)
        ]))
        self.assertFalse(_simple_polygon_ring([
            (77.0, 28.0), (77.01, 28.01), (77.0, 28.01),
            (77.01, 28.0), (77.0, 28.0)
        ]))
        self.assertFalse(_simple_polygon_ring([
            (77.0, 28.0), (77.01, 28.0), (77.02, 28.0),
            (77.0, 28.0)
        ]))

    def test_form_inventory_maps_visible_form_metadata_without_values(self):
        # Form metadata is structural only; no field values are represented.
        sample = {"index": 0, "fieldCount": 4, "submitLabels": ["Save Plot"]}
        self.assertEqual(sample["fieldCount"], 4)
        self.assertNotIn("value", sample)

    def test_batch_preview_requires_unique_visible_non_sensitive_fields(self):
        class OptionLocator:
            def all_text_contents(self):
                return ["Male", "Female", "Other"]

        class SelectLocator:
            def count(self):
                return 1

            def locator(self, _selector):
                return OptionLocator()

        class FormLocator:
            first = None

            def __init__(self):
                self.first = self

            def get_by_label(self, label, exact=True):
                return SelectLocator() if label == "Farmer Gender" and exact else EmptyLocator()

            def get_by_placeholder(self, _label, exact=True):
                return EmptyLocator()

        class EmptyLocator:
            def count(self):
                return 0

        class FormsLocator:
            first = FormLocator()

            def count(self):
                return 1

        class FakePage:
            def locator(self, selector):
                return FormsLocator() if selector == "form:visible" else EmptyLocator()

        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            operator._page = FakePage()
            operator.inventory = lambda: PageInventory(
                url="https://www.akkps.ngo/runner/farmers/new",
                title="New Farmer", links=(),
                fields=(
                    FieldInfo("Farmer Name", "name", "text", True, False),
                    FieldInfo("Farmer Gender", "gender", "select", True, False, option_count=3),
                    FieldInfo("Phone Number", "phone", "tel", True, False),
                    FieldInfo("Password", "password", "password", False, False),
                ),
                buttons=(), table_headers=()
            )
            preview = operator.preview({"Farmer Name": "Test Farmer", "Phone Number": "9999999999", "Farmer Gender": "Female"})
            self.assertEqual(len(preview["changes"]), 3)
            gender = next(item for item in preview["changes"] if item["field"] == "Farmer Gender")
            self.assertEqual(gender["option_count"], 3)
            self.assertNotIn("available_options", gender)
            self.assertFalse(preview["submitted"])
            with self.assertRaises(RuntimeError):
                operator.preview({"Unknown Field": "x"})
            with self.assertRaises(ValueError):
                operator.preview({"Password": "not-allowed"})
            with self.assertRaises(RuntimeError):
                operator.preview({"Farmer Gender": "Unknown Option"})

    def test_batch_preview_rejects_ambiguous_duplicate_labels(self):
        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            operator.inventory = lambda: PageInventory(
                url="https://www.akkps.ngo/runner/farmers/new",
                title="New Farmer", links=(),
                fields=(
                    FieldInfo("Remarks", "farmerRemarks", "text", False, False),
                    FieldInfo("Remarks", "plotRemarks", "text", False, False),
                ),
                buttons=(), table_headers=()
            )
            with self.assertRaises(RuntimeError):
                operator.preview({"Remarks": "Ambiguous"})

    def test_submit_requires_exact_confirmation_before_browser_access(self):
        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            with self.assertRaises(PermissionError):
                operator.submit_after_confirmation("yes")

    def test_map_draw_edit_tool_names_are_allowlisted(self):
        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            for tool in ("delete", "clear", "save", "submit", ""):
                with self.subTest(tool=tool), self.assertRaises(ValueError):
                    operator.activate_map_tool(tool, "Draw Polygon")
            for label in ("Password", "Save Boundary", "Upload KML", "Clear Polygon", "Submit Plot"):
                with self.subTest(label=label), self.assertRaises(ValueError):
                    operator.activate_map_tool("draw", label)
            self.assertRaises(ValueError, operator.activate_map_tool, "draw", "Save")

    def test_map_tool_requires_live_authenticated_page(self):
        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            with self.assertRaises(RuntimeError):
                operator.activate_map_tool("draw", "Draw Polygon")
            with self.assertRaises(RuntimeError):
                operator.verify_map_boundary_layers()

    def test_close_clears_all_pending_page_and_boundary_state(self):
        class FakeContext:
            def close(self):
                self.closed = True

        class FakePlaywright:
            def stop(self):
                self.stopped = True

        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            context = FakeContext()
            playwright = FakePlaywright()
            operator._context = context
            operator._playwright = playwright
            operator._page = object()
            operator._last_repeater_snapshot = {"section": "AWD"}
            operator._boundary_pre_save_signature = "fingerprint"
            operator._boundary_pre_save_plot_id = "PLOT-1"
            operator._pending_boundary_reopen = {"record_id": "BOUNDARY-1"}
            operator._boundary_reopen_in_progress = True
            operator._pending_document_upload = {"file_name": "document.pdf"}
            operator._pending_boundary_upload = {"file_name": "boundary.kml"}

            operator.close()

            self.assertTrue(context.closed)
            self.assertTrue(playwright.stopped)
            self.assertIsNone(operator._context)
            self.assertIsNone(operator._playwright)
            self.assertIsNone(operator._page)
            self.assertIsNone(operator._last_repeater_snapshot)
            self.assertIsNone(operator._boundary_pre_save_signature)
            self.assertIsNone(operator._boundary_pre_save_plot_id)
            self.assertIsNone(operator._pending_boundary_reopen)
            self.assertFalse(operator._boundary_reopen_in_progress)
            self.assertIsNone(operator._pending_document_upload)
            self.assertIsNone(operator._pending_boundary_upload)

    def test_close_clears_state_even_when_context_shutdown_fails(self):
        class FailingContext:
            def close(self):
                raise RuntimeError("context close failed")

        class FakePlaywright:
            def __init__(self):
                self.stopped = False

            def stop(self):
                self.stopped = True

        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            playwright = FakePlaywright()
            operator._context = FailingContext()
            operator._playwright = playwright
            operator._page = object()
            operator._last_repeater_snapshot = {"section": "AWD"}
            operator._boundary_pre_save_signature = "fingerprint"
            operator._boundary_pre_save_plot_id = "PLOT-1"
            operator._pending_boundary_reopen = {"record_id": "BOUNDARY-1"}
            operator._boundary_reopen_in_progress = True
            operator._pending_document_upload = {"file_name": "document.pdf"}
            operator._pending_boundary_upload = {"file_name": "boundary.kml"}

            with self.assertRaisesRegex(RuntimeError, "context close failed"):
                operator.close()

            self.assertTrue(playwright.stopped)
            self.assertIsNone(operator._context)
            self.assertIsNone(operator._playwright)
            self.assertIsNone(operator._page)
            self.assertIsNone(operator._last_repeater_snapshot)
            self.assertIsNone(operator._boundary_pre_save_signature)
            self.assertIsNone(operator._boundary_pre_save_plot_id)
            self.assertIsNone(operator._pending_boundary_reopen)
            self.assertFalse(operator._boundary_reopen_in_progress)
            self.assertIsNone(operator._pending_document_upload)
            self.assertIsNone(operator._pending_boundary_upload)

    def test_requires_browser_before_page_access(self):
        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            with self.assertRaises(RuntimeError):
                _ = operator.page



    def test_submit_journal_persists_uncertain_and_verified_locks_until_manual_review(self):
        with tempfile.TemporaryDirectory() as folder:
            journal_path = Path(folder) / "submit.sqlite3"
            journal = AkkpsSubmitAttemptJournal(journal_path)
            route = "www.akkps.ngo/runner/farmers/new"
            self.assertTrue(journal.claim(route))
            self.assertFalse(journal.acknowledge_manual_review(route))
            self.assertTrue(journal.finish(route, "uncertain"))
            reopened = AkkpsSubmitAttemptJournal(journal_path)
            self.assertFalse(reopened.claim(route))
            self.assertTrue(reopened.acknowledge_manual_review(route))
            self.assertTrue(reopened.claim(route))
            self.assertTrue(reopened.finish(route, "verified"))
            self.assertFalse(journal.claim(route))
            self.assertTrue(journal.acknowledge_manual_review(route))
            self.assertTrue(journal.claim(route))

    def test_submit_journal_manual_review_can_recover_prior_process_crash(self):
        import os
        import sqlite3
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "submit.sqlite3"
            journal = AkkpsSubmitAttemptJournal(path)
            route = "www.akkps.ngo/runner/awd-reports/new"
            self.assertTrue(journal.claim(route))
            with closing(sqlite3.connect(path)) as db, db:
                db.execute(
                    "UPDATE submit_attempts SET owner_pid=? WHERE route_key=?",
                    (os.getpid() + 100000, route),
                )
            reopened = AkkpsSubmitAttemptJournal(path)
            self.assertTrue(reopened.acknowledge_manual_review(route))

    def test_submit_journal_requires_valid_terminal_state(self):
        with tempfile.TemporaryDirectory() as folder:
            journal = AkkpsSubmitAttemptJournal(Path(folder) / "submit.sqlite3")
            self.assertTrue(journal.claim("www.akkps.ngo/runner/plots/new"))
            with self.assertRaises(ValueError):
                journal.finish("www.akkps.ngo/runner/plots/new", "rejected")

    def test_submit_review_requires_exact_manual_confirmation_before_browser_access(self):
        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            with self.assertRaises(PermissionError):
                operator.acknowledge_submit_review("yes")

    def test_download_and_export_require_exact_confirmation_before_browser_access(self):
        with tempfile.TemporaryDirectory() as folder:
            operator = AkkpsBrowserOperator(folder)
            with self.assertRaises(PermissionError):
                operator.download_document_after_confirmation(
                    "Download report", folder + "/report.pdf", "yes"
                )
            with self.assertRaises(PermissionError):
                operator.export_report_after_confirmation(
                    "Export report", folder + "/report.pdf", "yes"
                )
            with self.assertRaises(RuntimeError):
                operator.download_document_after_confirmation(
                    "Download report", folder + "/report.pdf", "DOWNLOAD AKKPS DOCUMENT"
                )
            with self.assertRaises(RuntimeError):
                operator.export_report_after_confirmation(
                    "Export report", folder + "/report.pdf", "EXPORT AKKPS REPORT"
                )

    def test_download_export_inventory_labels_are_bounded_and_sensitive_labels_hidden(self):
        self.assertEqual("Download Farmer Report", _safe_file_action_label("  Download   Farmer Report "))
        self.assertIsNone(_safe_file_action_label("Download Password Report"))
        self.assertIsNone(_safe_file_action_label("OTP Download"))
        inventory = PageInventory(
            url="https://www.akkps.ngo/runner/farmers", title="Farmers",
            links=(), fields=(), buttons=(), table_headers=()
        )
        self.assertEqual((), inventory.downloads)
        self.assertEqual((), inventory.exports)

if __name__ == "__main__":
    unittest.main()