# Universal Command Automation — 10-task implementation tracker

Repository: `inde2021-coder/SHRADDHA-AI-v0.19.0`  
Working branch: `feat/shraddha-web-frontend`  
Merge target: `main` (only after final validation and review)

This tracker separates source implementation from physical-device and live-account acceptance. A source feature is not considered production-accepted until the consolidated verification and required manual evidence are recorded.

| # | Work item | Main implementation | Current source status |
|---|---|---|---|
| 1 | Hindi/English/Hinglish natural-command understanding | `OfflineUniversalCommandParser`, `UnifiedCommandIntentRouter`, `UniversalVisibleTaskPlanner` | Implemented; unknown/conflicting targets fail closed |
| 2 | Universal Android screen execution | `OperatorEngine`, accessibility capture, target resolution and postcondition verification | Implemented; OPPO Android 15 physical acceptance remains |
| 3 | No per-task training requirement | `OperatorActivity.routeNaturalCommand()` sends new commands through consent-gated planning; learned profiles remain optional | Implemented; one-time cloud screen-planning consent is still required for AI planning |
| 4 | App/website profiles and switching | Encrypted app-scoped `AppProfileStore`; named HTTPS `WebsiteProfileStore`; browser workspace profile controls | Implemented in source; profile switching needs Windows UI acceptance |
| 5 | Universal Task Planner connected to real execution | `MainBrain.executeUniversalVisibleCommand()` validates, journals, queues and starts typed workflows | Implemented |
| 6 | Adapter Registry connected to Android/Windows actions | `UniversalCommandAdapterRegistry`, Android Accessibility adapter and Windows companion adapter | Implemented; physical paired-device acceptance remains |
| 7 | Confirmation and safety integration | `OperatorSafetyPolicy`, target/context checks, explicit send rules, independent postconditions, voice side-effect verification gate | Implemented; manual policy acceptance remains |
| 8 | Workflow save/replay | Encrypted command journal, scheduler store, checkpoint/recovery and idempotency controls | Implemented; recovery instrumentation added |
| 9 | Failure recovery/retry | Command + voice journal reconciliation, Operator recovery controls, bounded retries, cancel/skip and Android/Windows rate limits | Implemented in source; PC uncertain-action startup gate, operator-only reconciliation, fail-closed journal I/O, conservative outcome mapping and evidence-path checks added; device acceptance remains |
| 10 | Android UI/E2E coverage | JVM policy tests, Android instrumented journal tests, recovery screen UI instrumentation test | Test source exists; consolidated run and screenshot review remain pending |

## Latest source-audit additions (2026-12-25)

- PC action journal I/O failure blocks dispatch or leaves the action uncertain.
- Only a verified successful postcondition or explicit no-dispatch rejection is terminal in the PC journal.
- Generic execution errors/timeouts are not treated as proof that no side effect occurred.
- Interrupted PC actions can be listed and reconciled only after a local operator inspects the target; the evidence hash identifies file bytes but is not independent proof.
- Recovery evidence rejects symbolic-link path components.
- Regression tests were added for outcome mapping, uncertain side effects, and recovery evidence handling. They have not yet been executed.

## Verification gates still required

- One consolidated Main-head CI run after coding is complete.
- OPPO Android 15: Accessibility capture, target resolution, app switching, pause/cancel, journal recovery and no-replay checks.
- Physical Windows PC: UI Automation, website profile switching, PC adapter recovery and paired-device reconnect checks.
- Sanctioned test accounts: WhatsApp, Instagram, email and browser end-to-end send/reply/attachment/like/comment/follow/share/publish scenarios. No live account result is implied by source implementation.
- Record actual test output and evidence before closing Issue #131.

## Safety notes

- No uncertain external side effect is automatically retried.
- A generic tool acknowledgement is not proof that a message, post or device mutation completed.
- Website profiles store only a safe HTTPS origin/path and display label; query strings, fragments, credentials and form values are excluded.
- Android external UI clicks and long-presses are burst-limited per app using a monotonic clock, with action-label matching that avoids ordinary sentences such as “Would you like to continue?”; the Windows workflow engine has a separate per-capability action limit.
