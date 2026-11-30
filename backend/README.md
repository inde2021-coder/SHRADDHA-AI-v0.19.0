# Shraddha AI Backend Provider Routing

## Automatic AI provider failover

The authenticated gateway supports `provider: "auto"` for text chat, summarization, task planning, Studio work, Expert Assist, and vision analysis.

- Only providers with non-empty server-side API keys are eligible.
- The gateway tries providers sequentially and returns the provider that produced the successful response.
- A manually selected provider remains fixed; it does not silently switch to another provider.
- API keys are never returned by the provider-status endpoint.
- Vision auto-routing is limited to OpenAI, Gemini, and Anthropic because the other configured providers are not wired to the vision API.

Configure the order in the backend environment:

```dotenv
AI_DEFAULT_PROVIDER=gemini
AI_PROVIDER_ORDER=gemini,openai,anthropic,groq,perplexity
```

The default provider is attempted first, followed by the comma-separated order and then the remaining supported providers. Unconfigured providers are skipped. Unknown names and duplicates are ignored.

If all configured providers fail, the gateway returns an error describing provider names and bounded error messages; it never reports a fabricated answer.

## AI task plan safety

The task planner output is normalized server-side. Device controls, app launches, text entry, camera/screen viewing, and data sharing are always marked as requiring user approval even if a model incorrectly returns `requiresApproval: false`. Unknown tools, malformed steps, oversized fields, and steps beyond the first eight are discarded.

## Tests

Run:

```sh
node --test backend/provider-routing.test.js
node --test backend/plan-safety.test.js
node --check backend/server.js
```

Automatic routing requires a deployed gateway and at least one provider API key. Provider API usage and billing remain subject to each provider account.

## Authorized social publishing

`POST /api/social/publish` is protected by the gateway token, Firebase owner identity and rate limit. It supports Telegram Bot API and Mastodon text/image/video posts, Bluesky, LinkedIn and X text posts, Facebook Page image/video posts, and Instagram professional-account Feed/Reel/Story publishing. The Android Social Publisher and voice tool use exact-preview approval; publishing requests require a stable request ID and a Firestore-backed replay claim before provider dispatch. An ambiguous provider result is not automatically retried. Scheduled posts are owner-scoped in Firestore and dispatched by the authenticated scheduler workflow.

Server-only configuration:
- Telegram: `TELEGRAM_BOT_TOKEN` and `TELEGRAM_CHAT_ID`.
- Mastodon: `MASTODON_BASE_URL`, `MASTODON_ACCESS_TOKEN`, optional `MASTODON_VISIBILITY` (defaults to `unlisted`).
- Bluesky: `BLUESKY_IDENTIFIER` and `BLUESKY_APP_PASSWORD`.
- LinkedIn: `LINKEDIN_ACCESS_TOKEN`, `LINKEDIN_AUTHOR_URN` and `LINKEDIN_VERSION`.
- X: `X_OAUTH_CLIENT_ID`, `X_OAUTH_REDIRECT_URI` and `X_OAUTH_ENCRYPTION_KEY`. Configure an X OAuth 2.0 public client with Authorization Code + PKCE and register the exact HTTPS callback `/api/social/x/oauth/callback`. Required scopes: `tweet.read tweet.write users.read media.write offline.access`. Tokens are stored encrypted in the owner-scoped Firestore socialOAuthConnections collection and refreshed server-side.
- Facebook: `FACEBOOK_PAGE_ID`, `FACEBOOK_PAGE_ACCESS_TOKEN` and `META_GRAPH_API_VERSION`.
- Instagram: `INSTAGRAM_ACCOUNT_ID`, `INSTAGRAM_ACCESS_TOKEN` and `META_GRAPH_API_VERSION`.

The Mastodon host must be a public HTTPS origin. X supports text posts, JPEG/PNG image attachments, MP4 video and GIF uploads (bounded to 8 MiB in this app flow). The Android app opens the X consent page, then checks connection state with the gateway. Tokens are never returned to the app or logged. YouTube video publishing uses the separate Android resumable uploader. Telegram bot posting is limited to the configured destination; Mastodon account scopes and visibility remain subject to the token owner's grants.


## Visual Lens analysis modes

The authenticated `POST /api/vision` route accepts `mode` values `general`, `objects`, `document`, and `machine`. Object mode structures visible objects/counts/relationships without identifying people. Document mode transcribes legible content and marks uncertain text. Machine mode separates visible observations from possible causes and includes electrical/mechanical safety boundaries. These are model-guidance modes, not calibrated measurement, guaranteed OCR, or a certified equipment diagnosis. Image quality and provider capability affect results.

## Firebase multi-device recovery

The Android Cloud workspace supports manual, consent-gated encrypted recovery bundles in addition to the original single-note vault. The bundle currently includes selected local collections: person directory, child profile/care log, task inbox, workflow checkpoints, encrypted app-training profiles, encrypted Expert Project Library, active project, digital twin, knowledge graph, and the SecureMemoryVault note. It does not include passwords, API tokens, device pairing credentials, Firebase credentials, face/voice biometric templates, or arbitrary app files.

Before using it, configure the Firebase Android app values in `local.properties` and deploy the repository's `firestore.rules` to the Firebase project. The rules scope all reads and writes to the authenticated user's own vault documents. Listing is owner-only for the recovery history picker; deletion is restricted to older recovery revision documents so automatic retention can prune them. The bundle is encrypted on the device using AES-256-GCM with a PBKDF2-HMAC-SHA256 key derived from the account password; Firestore stores ciphertext. Up to 10 encrypted recovery revisions are retained; the app can list and restore an older snapshot. Restore requires the same account password and explicit consent, then shows the selected collections before local replacement.

This is manual backup/restore, not continuous background sync. Firebase configuration, email/password authentication, Firestore rules, and a successful second-device restore must be verified in the user's own Firebase project.


## Provider-integrated SMS and WhatsApp

The authenticated `POST /api/messages/send` route can submit SMS or WhatsApp messages through Twilio. Configure these environment variables in the backend hosting dashboard (never in Android or source control):

- `TWILIO_ACCOUNT_SID`
- `TWILIO_AUTH_TOKEN`
- `TWILIO_SMS_FROM` (E.164 SMS-enabled sender)
- `TWILIO_WHATSAPP_FROM` (Twilio WhatsApp sender, normally `whatsapp:+...`)

The Android app uses the existing HTTPS Voice Gateway URL and gateway token. The route accepts only E.164 recipients, an explicit channel, message text and a request ID. App-side recipient/message confirmation remains mandatory. A provider acceptance response is not proof of handset delivery. WhatsApp templates, opt-in, approved sender setup, country rules and Twilio account approval remain subject to Twilio requirements. If the provider route is configured but rejects a request, the app does not silently fall back to local sending (to avoid duplicate messages).

## WhatsApp Cloud API delivery/read webhooks (Windows Independent Brain)

The Windows Independent Brain can send directly through Meta's official WhatsApp Cloud API using credentials in Windows Credential Manager. This is separate from the Twilio /api/messages/send route above.

Configure these backend-only environment variables:
- META_APP_SECRET: App Secret from the Meta developer app that owns the WhatsApp webhook.
- META_WEBHOOK_VERIFY_TOKEN: a long random value you choose; enter the same value in Meta Webhooks configuration.

In Meta App Dashboard → Webhooks, select the WhatsApp Business Account object, set the callback URL to https://YOUR-BACKEND/api/webhooks/whatsapp/cloud, enter the matching verify token, and subscribe the WhatsApp Business Account to the messages field. The GET challenge is checked against the configured token. Every POST is verified against the exact raw request body using X-Hub-Signature-256 (HMAC-SHA256); unsigned or invalid requests are rejected.

Status events are persisted in the server-only Firestore collection whatsappCloudMessageStatuses, keyed by a SHA-256 hash of the provider wamid. The record stores the provider message ID, status, provider timestamp, error code and update time—not the recipient or message body. Duplicate and out-of-order events are ignored; a later event cannot downgrade a confirmed read receipt. Supported statuses are sent, delivered, read and failed.

An authenticated owner can query POST /api/whatsapp/cloud/status with a JSON body containing messageId (for example, wamid...) using the gateway bearer token and Firebase ID token. A missing webhook event is returned as accepted with deliveryConfirmed=false; only delivered or read sets deliveryConfirmed=true. Configure Firebase service-account credentials for the backend so webhook events can be stored. Do not put the Meta App Secret or verify token in Android or commit real values.


### Durable SMS/WhatsApp idempotency retention

The message-send replay guard stores only a SHA-256 request fingerprint, state and timestamps in the server-only Firestore collection `messageSendRequests`. It does not store recipient numbers or message text. The `expiresAt` field is written as a Firestore timestamp:
- sent and ambiguous provider outcomes are retained for 24 hours;
- definite provider rejections use a five-minute retry cooldown;
- request IDs are hashed before being used as Firestore document IDs.

Enable Firestore TTL for collection group `messageSendRequests` on field `expiresAt` in the production Firebase project. The API checks the timestamp in every transaction, so TTL cleanup is storage hygiene rather than the correctness boundary; Firestore TTL deletion itself is asynchronous. The collection is server-admin-only and is intentionally not exposed by client Firestore rules.
