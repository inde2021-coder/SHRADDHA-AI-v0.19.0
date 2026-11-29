# Trained workflow routing safety

Natural-language matching to a trained workflow is not authorization to perform a destructive or consequential action.

The router refuses automatic dispatch for delete/remove, payment/purchase and publish commands, including common Hindi inflections and Hinglish phrases. It also refuses a single clause that combines multiple distinct action verbs; the caller must split the request into ordered steps and run the normal plan preflight/approval flow.

This guard is intentionally fail-closed. It does not provide a confirmation UI or execute any action. A future approved workflow integration must collect explicit, step-specific consent before invoking a high-impact action.

## Offline Universal Command fast path

- Explicit app-launch commands such as `open Chrome`, `WhatsApp खोलो`, and `YouTube chalu karo` are parsed locally before any cloud screen-planning consent prompt.
- The offline parser accepts only a single, explicitly named app-launch intent. It does not infer recipients, messages, field values, buttons, or destructive actions.
- App resolution must produce one unique installed launcher target; ambiguous or missing app labels fail closed in the Android accessibility service.
- All other commands continue through the existing consent-gated planner and fresh-screen validation path. No App Training profile is required for this app-launch fast path.
