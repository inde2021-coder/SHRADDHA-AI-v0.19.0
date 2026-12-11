# Shraddha AI Web Preview

Responsive Hindi-first browser frontend for the Shraddha AI Android project.

## Current scope
- Responsive chat shell and navigation
- Browser speech recognition where supported and speech synthesis
- Tool cards and project information
- Health check against the existing Render relay

## Important limitations
This is an initial web UI preview, not a full port of the Android app. Chat responses are demo-mode. Real AI chat must be connected through Firebase Authentication and the existing authenticated backend gateway. Never expose GATEWAY_TOKEN or provider API keys in browser JavaScript. Android-only device control, offline models, APK functions, and native permissions are not available in this web build.

## Local run
Serve this directory with a static HTTP server, for example: python -m http.server 8080.
