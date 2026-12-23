# SHRADDHA AI Design System v0.11.0

- Direction: cinematic 3D command cockpit, not a flat chat app.
- Base: midnight navy (#070B14); layered deep-teal panels (#0C202D, #102B37, #173540).
- Accents: luminous cyan (#68E7EA), aqua (#8CE8E7), cool mint status (#69E7C0).
- Shared glass cards and top bars cap their content width at 760dp and center on wide windows; phone layouts continue to use the available width.
- Settings, Voice and Chat workspaces also center their primary content column at a 760dp maximum on wide windows; narrow phone layouts remain full-width. This keeps controls, settings rows and voice controls from spreading across ultra-wide displays.
- Chat message bubbles also cap at 760dp while preserving start/end alignment, preventing long messages from stretching across ultra-wide windows.
- Hero: large animated orb beside concise identity and voice action.
- Home ring animation is fully suspended (not merely frozen at a zero target) when Reduced Motion is enabled; the Voice workspace orb is capped at 360dp so tablet and split-window layouts do not scale it without bound.
- Work proof: live workspace panel is empty/waiting until a real screen/task stream arrives.
- Navigation: named workspaces; no duplicate controls for the same action.
- Cards: 19–30dp corners, subtle edge stroke, restrained elevation, compact hierarchy.
- Accessibility: preserve readable contrast, labelled 48dp-class tap targets, scalable text, and the saved Reduced Motion preference. Home orbital animation and the shared orb renderer must not animate continuously when Reduced Motion is enabled.
- Content rule: never show fabricated "online", "working", percentage or task-complete indicators.


## Pending branch glass-depth pass — 22 November 2026

The shared `MainActivity.section()` surface now uses a three-layer deep-teal gradient, cyan edge stroke, increased elevation and restrained aqua title glow. Because the helper is shared, this updates the common card surface across the programmatic workspaces rather than styling only the Home screen. Existing action buttons already use a raised gradient treatment and inputs retain inset styling.

This is a foundation pass, not the completed requested redesign. Each workspace still needs its own information hierarchy, purpose-built controls, responsive layout, empty/loading/error states, motion behavior tied to real state, and accessibility review. The custom orb's decorative motion must never be presented as proof that the microphone or camera is active.


The shared input factory now also uses a dark inset gradient, a visible cool-blue edge, minimum touch height and restrained elevation. Together with the raised gradient action buttons and layered workspace panels, this establishes consistent depth across the programmatic screens. Individual screen composition and full motion/accessibility treatment remain open work.


The user's accepted design direction is dark teal + cyan Premium Glass, not a purple/violet-first theme. Shared cards, inset inputs, raised actions and the Home energy orb now follow the teal/cyan palette while preserving the existing screens and functionality.


The native Home/Assistant 3D energy core now observes the real voice session state and microphone amplitude. Listening, thinking, speaking, connecting, idle and error states have different pulse/rotation behavior; mute suppresses the listening pulse, and accessibility text reports the real state rather than implying the microphone is active. The visual animation remains decorative when idle and does not imply camera activity.


The native energy core now respects the saved Reduced Motion preference: its continuous animator stops and the visual state remains static while accessibility state labels remain truthful. The preference is refreshed when the activity resumes.


The Visual Lens workspace now uses the shared teal glass cards/buttons and the configured assistant identity. Its active/starting/off label is backed by process-aware service state rather than a screen-local boolean, so reopening the screen does not falsely claim that the camera is running. The foreground camera service continues to expose Android's privacy indicator and notification.


The native Home energy core now reads the saved `NovaOrbStyle` selection, including Nova, Aurora, Plasma, Glass, Energy, Minimal, Archer and Saturn presets. The native renderer changes ring count, palette, orbital geometry and motion rate by preset, and refreshes the choice when the activity resumes.

- Shared action buttons keep a 50dp minimum touch height while allowing a 72dp minimum width and 12dp horizontal inset, so short actions fit compact rows without forcing every button to consume 96dp; longer labels wrap to two lines with ellipsis as a final guard.
