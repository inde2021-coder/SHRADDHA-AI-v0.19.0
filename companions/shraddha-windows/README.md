# Shraddha AI Windows Independent Brain Adapter

This package implements the Windows side of the versioned Android/Windows Brain Interop Protocol.

- brain_protocol.py validates schema version 1, task identity, ordered dependencies, risk, approval policy and idempotency keys.
- workflow_runtime.py stores workflow state using Windows DPAPI, enforces exact-step approval, dependency order, one-time receipts, pause/resume/stop, and fail-closed recovery.
- The runtime does not execute PowerShell, shell commands, browser actions, or file mutations. The Windows Operator must map an allow-listed capability to a typed adapter and execute only ready_step after its own permission checks.
- A process restart changes interrupted RUNNING workflows to NEEDS_REVIEW; it never replays a possibly completed external action.
- No cloud sync or API credentials are stored by this package.

The wire fields match app/src/main/java/in/shraddha/ai/core/brain/BrainInteropProtocol.kt. Keep schema versions synchronized.
