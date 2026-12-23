# Shraddha AI UI acceptance baseline

## Identity
- The visible product identity is **Shraddha AI** only.
- The launcher, About screen, navigation, share target and PC companion use Shraddha AI labels.
- Legacy Kotlin package/class names are implementation details and must never appear as visible product copy.

## Visual system
- App-wide default is the accepted dark teal + cyan Premium Glass palette: midnight navy background (#070B14), deep-teal surfaces (#0C202D / #102B37 / #173540), cyan accent (#68E7EA), aqua secondary (#8CE8E7), and readable near-white text.
- Use the shared Nova spacing, typography, depth and color tokens. Avoid one-off page backgrounds that contradict the active theme.
- Use glass surfaces with restrained borders and shadows; avoid oversized blocks and repeated explanatory paragraphs.
- Keep primary actions visually distinct, secondary actions compact, and destructive actions explicitly confirmed.
- Preserve accessibility contrast, touch target size, reduced-motion support and Android system bars.

## Navigation and density
- Main navigation uses Home, Assistant, Experts and More, with the central voice action. History and Settings remain reachable through their existing grouped navigation/actions; advanced tools stay inside relevant workspaces rather than becoming permanent tabs.
- Device Center and Visual Lens should prioritize pairing/voice or camera/voice workflows; secondary controls stay subordinate.

## About and release metadata
- About shows the configured Shraddha AI name, version/build, developer details and copyright.
- Capability descriptions must distinguish implemented, optional, permission-gated and not-yet-verified features.

## Current branch changes
- `MainActivity` applies `NovaTheme` with the user's saved theme and reduced-motion preferences; the default dark palette is the canonical teal + cyan Premium Glass system.
- `nightSky()` uses the same dark palette instead of a fixed lavender background.
- Main bottom navigation uses the Shraddha-branded component name.
- About screen title is consistent with Shraddha AI.
- The Home hero orbital rings respect the saved Reduced Motion preference.
- Shared glass cards and top bars use a centered 760dp maximum content width on wide windows, while remaining full-width on phones.
- Chat bubbles cap at 760dp and retain sender alignment on wide windows; the Voice orb caps at 360dp on tablets and split-window layouts.
- Settings, Voice and Chat root content columns are centered and capped at 760dp on wide windows; phone layouts use the available width.
- Home ring animation coroutines are cancelled while Reduced Motion is enabled, rather than continuing a zero-distance infinite animation.


## Validation boundary
- Responsive card/top-bar width, palette alignment, and Home reduced-motion source changes are committed to the active feature branch.
- Android build, unit tests, emulator checks, and physical-device UI review remain deferred until the requested module coding is complete; no test or APK build is claimed by this source update.
