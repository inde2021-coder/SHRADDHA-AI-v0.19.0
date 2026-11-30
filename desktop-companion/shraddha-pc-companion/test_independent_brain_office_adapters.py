"""Regression tests for Office COM startup and security configuration."""
import sys
import types
import unittest
from unittest.mock import Mock, patch

import independent_brain_office_adapters as office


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
