# Universal command routing and safety

Natural-language command planning is not authorization to perform an arbitrary side effect. Shraddha has two separate paths: a local offline parser for a small set of explicit app-launch commands, and a consent-gated live-screen planner for supported UI workflows. New UI commands do not require the user to pre-teach every workflow, but every target/value is checked against the literal command and freshly observed screen.

## Live-screen planner

- The user must enable the separate cloud screen-planning consent. The planner receives a bounded current-screen inventory with editable values and password fields omitted.
- The model may propose only the typed actions supported by `UniversalVisibleTaskPlanner`; the app validates JSON, target scope, exact user-supplied values, explicit navigation intent, unique targets and visible postconditions before queuing.
- After every screen transition, the Operator re-observes the UI and resolves the next target again. It never reuses stale coordinates or claims success from a click alone.
- Unsupported actions, hidden endpoints, credentials, OTP/PIN fields, ambiguous targets and unverified outcomes fail closed. The write-ahead journal is committed before dispatch; uncertain external sends are not automatically retried.
- A clearly dictated one-to-one message can proceed without a second approval only when the command names one recipient, the same recipient is selected in a prior step, the exact user-provided message is typed, and the final target is the exact Send control. At runtime the live screen must contain one unique matching recipient, and the resulting message must pass independent delivery evidence. Group/broadcast sends and all other public/destructive actions remain approval-gated.
- Share, comment, follow/unfollow, publish/submit, delete, payment and purchase are not made automatic merely because they appear in a model plan. They require the applicable explicit, step-specific approval and provider/OS permissions.

## Offline Universal Command fast path

- Explicit app-launch commands such as `open Chrome`, `WhatsApp खोलो`, and `YouTube chalu karo` are parsed locally before any cloud screen-planning consent prompt.
- The offline parser accepts only a single, explicitly named app-launch intent. It does not infer recipients, messages, field values, buttons, or destructive actions.
- App resolution must produce one unique installed launcher target; ambiguous or missing app labels fail closed in the Android accessibility service.
- Other commands use the consent-gated planner and fresh-screen validation path. App Training remains available for reusable routines, not a prerequisite for every new UI command.
