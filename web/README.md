# Shraddha AI Web

Responsive Hindi-first browser frontend for the Shraddha AI project.

## Current integration

- Google sign-in through Firebase Authentication.
- Chat prompts are sent to the secure Render relay at `/api/chat`.
- The browser obtains a Firebase ID token and sends it in the `X-Firebase-ID-Token` header.
- The relay verifies the Firebase ID token and routes the prompt to a configured AI provider.
- The browser never receives the gateway token or provider API keys.
- Browser speech recognition and speech synthesis are available where supported.
- Android-only device control, native permissions, APK operations, and offline Android models are not browser features.

## Required Firebase Web configuration

The checked-in `firebase-config.js` intentionally leaves `apiKey` empty. Before enabling Google sign-in, set `window.SHRADDHA_FIREBASE_CONFIG.apiKey` to the **Web API key** from Firebase Console → Project settings → Your apps → Web app.

Also confirm in Firebase Console:

1. Google is enabled under Authentication → Sign-in method.
2. The deployed Web hostname is listed under Authentication → Settings → Authorized domains.
3. The Firebase Web app belongs to project `shraddha-ai-1d3bf`.

The Web API key is public client configuration; do not put a Firebase service-account private key, `GATEWAY_TOKEN`, or AI provider key in this file.

## Backend configuration

The existing secure relay must be deployed and have its AI provider credentials configured. Its CORS allowlist includes the Render Web hostname. Ordinary Web chat uses Firebase ID-token verification and does not require exposing a gateway secret to the browser.

Other privileged backend features (for example durable Firestore-backed messaging and scheduling) may require server-side Firebase Admin credentials and their own owner authorization settings.

## Local run

Serve this directory over HTTP, for example:

```sh
python -m http.server 8080
```

For local browser testing, use a hostname already allowed by Firebase and the relay CORS configuration, or add the exact local origin to the appropriate configuration before testing.
