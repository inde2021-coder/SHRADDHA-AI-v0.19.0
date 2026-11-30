"""Regression tests for Office COM startup and security configuration."""
import sys
import tempfile
import types
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import independent_brain_office_adapters as office
from independent_brain_dispatch import WindowsCapabilityDispatcher


class OfficeComStartupTests(unittest.TestCase):
    def _fake_modules(self, app):
        pythoncom = types.ModuleType("pythoncom")
        pythoncom.CoInitialize = Mock()
        pythoncom.CoUninitialize = Mock()
        client = types.ModuleType("win32com.client")
        client.DispatchEx = Mock(return_value=app)
        win32com = types.ModuleType("win32com")
        win32com.client = client
        return pythoncom, win32com, client

    def test_dispatch_disables_alerts_and_office_macros_before_open(self):
        app = types.SimpleNamespace(Visible=True, DisplayAlerts=True, AutomationSecurity=1, Quit=Mock())
        pythoncom, win32com, client = self._fake_modules(app)
        with patch.dict(sys.modules, {
            "pythoncom": pythoncom,
            "win32com": win32com,
            "win32com.client": client,
        }):
            returned_pythoncom, returned_app = office._start_com("Excel.Application")
        self.assertIs(returned_pythoncom, pythoncom)
        self.assertIs(returned_app, app)
        self.assertFalse(app.Visible)
        self.assertEqual(app.DisplayAlerts, 0)
        self.assertEqual(app.AutomationSecurity, 3)
        pythoncom.CoInitialize.assert_called_once_with()
        pythoncom.CoUninitialize.assert_not_called()

    def test_excel_workbook_adapter_creates_and_names_a_new_workbook(self):
        with tempfile.TemporaryDirectory() as directory:
            worksheet = types.SimpleNamespace(Name="Sheet1")
            book = Mock()
            book.Worksheets = Mock(return_value=worksheet)
            book.SaveAs.side_effect = lambda path, FileFormat: Path(path).write_bytes(b"test-xlsx")
            app = types.SimpleNamespace(
                Workbooks=types.SimpleNamespace(Add=Mock(return_value=book)),
                Quit=Mock(),
            )
            pythoncom = types.SimpleNamespace(CoUninitialize=Mock())
            dispatcher = WindowsCapabilityDispatcher(Mock())
            office.register_office_adapters(dispatcher, directory)

            with patch.object(office, "_start_com", return_value=(pythoncom, app)):
                result = dispatcher._handlers["office.excel.create_workbook"]({
                    "instruction": "path=annual.xlsx\\nsheet=Sales"
                })

            self.assertTrue((Path(directory) / "annual.xlsx").is_file())
            self.assertEqual(worksheet.Name, "Sales")
            book.SaveAs.assert_called_once_with(str(Path(directory) / "annual.xlsx"), FileFormat=51)
            book.Close.assert_called_once_with(True)
            app.Quit.assert_called_once_with()
            pythoncom.CoUninitialize.assert_called_once_with()
            self.assertTrue(result.verified)
            self.assertIn("sha256=", result.evidence)

    def test_dispatch_failure_uninitializes_com(self):
        pythoncom, win32com, client = self._fake_modules(None)
        client.DispatchEx.side_effect = RuntimeError("Office is unavailable")
        with patch.dict(sys.modules, {
            "pythoncom": pythoncom,
            "win32com": win32com,
            "win32com.client": client,
        }):
            with self.assertRaisesRegex(RuntimeError, "Office is unavailable"):
                office._start_com("Word.Application")
        pythoncom.CoInitialize.assert_called_once_with()
        pythoncom.CoUninitialize.assert_called_once_with()


if __name__ == "__main__":
    unittest.main()
