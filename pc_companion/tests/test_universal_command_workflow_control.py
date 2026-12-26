import unittest

from pc_companion.remote_workflow_control import validate_remote_workflow_control


class RemoteWorkflowControlTests(unittest.TestCase):
    def setUp(self):
        self.now = 1_800_000_000_000
        self.request_id = "control_request_0001"

    def payload(self, **updates):
        value = {
            "command": "pause",
            "workflowId": "workflow_000001",
            "createdAt": self.now,
        }
        value.update(updates)
        return value

    def test_accepts_all_supported_control_commands(self):
        for command in ("pause", "resume", "cancel", "retry"):
            with self.subTest(command=command):
                self.assertEqual(
                    validate_remote_workflow_control(
                        self.request_id, self.payload(command=command), self.now
                    ),
                    (command, "workflow_000001"),
                )

    def test_allows_active_workflow_selection_without_an_id(self):
        self.assertEqual(
            validate_remote_workflow_control(
                self.request_id, self.payload(workflowId=""), self.now
            ),
            ("pause", ""),
        )

    def test_rejects_unknown_command_and_malformed_ids(self):
        invalid = [
            ("bad id", self.payload()),
            (self.request_id, self.payload(command="execute")),
            (self.request_id, self.payload(workflowId="../other")),
        ]
        for request_id, payload in invalid:
            with self.subTest(request_id=request_id, payload=payload), self.assertRaises(ValueError):
                validate_remote_workflow_control(request_id, payload, self.now)

    def test_rejects_expired_or_far_future_control(self):
        for timestamp in (self.now - 120_001, self.now + 60_001):
            with self.subTest(timestamp=timestamp), self.assertRaises(ValueError):
                validate_remote_workflow_control(
                    self.request_id, self.payload(createdAt=timestamp), self.now
                )

    def test_workflow_control_replay_guard_persists_across_restart(self):
        import tempfile
        from pathlib import Path
        from pc_companion.remote_workflow_control import RemoteWorkflowControlJournal

        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "workflow-controls.sqlite3"
            first = RemoteWorkflowControlJournal(path)
            self.assertTrue(first.claim("a" * 24, self.request_id, self.now, self.now))
            second = RemoteWorkflowControlJournal(path)
            self.assertFalse(second.claim("a" * 24, self.request_id, self.now, self.now))
            self.assertTrue(second.claim("b" * 24, self.request_id, self.now, self.now))

    def test_workflow_control_replay_guard_rejects_expired_requests(self):
        import tempfile
        from pathlib import Path
        from pc_companion.remote_workflow_control import RemoteWorkflowControlJournal

        with tempfile.TemporaryDirectory() as temp:
            journal = RemoteWorkflowControlJournal(Path(temp) / "workflow-controls.sqlite3")
            self.assertFalse(journal.claim(
                "a" * 24, self.request_id, self.now - 120_001, self.now
            ))
            self.assertFalse(journal.claim(
                "a" * 24, "bad id", self.now, self.now
            ))

    def test_rejects_unknown_workflow_control_fields_and_coercible_types(self):
        with self.assertRaises(ValueError):
            validate_remote_workflow_control(
                self.request_id, self.payload(extra="unexpected"), self.now
            )
        with self.assertRaises(ValueError):
            validate_remote_workflow_control(
                self.request_id, self.payload(command=["pause"]), self.now
            )

    def test_rejects_boolean_timestamp(self):
        with self.assertRaises(ValueError):
            validate_remote_workflow_control(
                self.request_id, self.payload(createdAt=True), self.now
            )


if __name__ == "__main__":
    unittest.main()
