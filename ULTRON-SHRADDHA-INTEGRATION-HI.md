# ULTRON → SHRADDHA integration audit (Hindi)

**स्थिति:** चल रहा compatibility audit; यह पूर्ण runtime integration या feature-complete होने का दावा नहीं है।  
**Target:** SHRADDHA v0.19.0  
**Upstream:** AbuZar-Ansarii/Ultron (read-only source)

## मुख्य निष्कर्ष

ULTRON के कई विचार SHRADDHA में पहले से मौजूद हैं। इसलिए पूरे ULTRON को दूसरी बार जोड़ना duplicate code, conflicting permissions और Windows/Android regressions पैदा कर सकता है। Integration का लक्ष्य उपयोगी capability को SHRADDHA के मौजूदा Main Brain, encrypted storage, Universal Command Gateway और paired PC companion के भीतर लाना है।

## Capability mapping

| ULTRON capability | SHRADDHA में मौजूदा आधार | निर्णय |
|---|---|---|
| Cerebro semantic knowledge graph | `KnowledgeGraph`, `KnowledgeGraphCodec`, `UnifiedMemoryRepository`, encrypted feature store | **Enhance**: existing encrypted graph के ऊपर multilingual semantic retrieval जोड़ना; दूसरा SQLite/plaintext memory store नहीं बनाना। |
| Workspace Matrix presets | `ProjectWorkspace`, PC companion capability registry, universal workflow planner | **Adapt**: `general`, `research`, `communications`, `social`, `creative` profiles को exact allowlist से जोड़ना; unrestricted desktop modes नहीं। |
| Chronos context monitor | `AndroidHealthSupervisor`, scheduler/WorkManager, PC companion workflow context | **Adapt**: opt-in, one-shot, read-only context/hardware signals; hidden surveillance, fatigue diagnosis या unsupported thermal/GPU claims नहीं। |
| Gesture Control | Android Visual Lens, Camera2 Live Eyes, ML Kit OCR और object detection | **Selective rebuild**: optional, visible camera permission, on-device hand landmarks और explicit gesture mapping; ULTRON का skin-colour heuristic copy नहीं करना। |
| Prometheus dynamic Python action synthesis | SHRADDHA Universal Command/Workflow systems और approval journals | **Defer / sandbox only**: generated code production host पर execute नहीं होगा; isolated, resource-limited, reviewed sandbox और explicit approval आवश्यक। |
| Dynamic action loader | SHRADDHA capability registry + command protocol + workflow engine | **Do not duplicate**: existing registry/protocol ही single execution gateway रहेगा। |
| Git Sentinel | GitHub integration, AKKPS and existing developer workflows | **Read-only candidate**: status/diff/log निरीक्षण पहले; auto-commit, push, pull, checkout या stash जैसे mutating operations अलग explicit approval और verified rollback के बिना नहीं। |
| Dev Agent / Code Helper | SHRADDHA AKKPS, App Builder और code workflows | **Enhance existing**: दूसरा unrestricted code-writing agent या dynamic action loader नहीं। |
| Workspace Recall | Encrypted local notes, memory repository और knowledge graph | **Do not duplicate**: copied snippets/commands के लिए अलग plaintext activity database नहीं। |
| Macro Protocol | Universal workflow planner, journal, pause/resume/cancel और per-step verification | **Do not duplicate**: existing workflow engine में सुरक्षित preset sequences ही जोड़ें। |
| Desktop / Ghost Pilot / Computer Control | Paired PC Companion, UI Automation, visible browser workspace, per-action approval | **Reuse existing**: raw shell, blind mouse automation और unrestricted process control नहीं। |
| Browser / Web Autopilot / Web Search | General Website Workspace, AKKPS browser operator, page reader and web search | **Reuse existing**: visible page, exact target, redaction और local confirmation लागू रहें। |
| Optical HUD / Screen Mind Read | Visual Lens, local OCR, accessibility snapshots and screen sharing | **Reuse existing**: hidden capture या unconsented cloud upload नहीं। |
| Network Auditor / Scanner / Airspace Sentinel | No verified equivalent in this integration branch | **Defer**: केवल user-owned target scope, passive-first checks, rate limits और explicit authorization के बाद। |
| Biometric Sentinel / Sentry Protocol | Existing biometric consent vault, liveness gate and device permissions | **Do not copy surveillance model**: face enrollment/verification केवल existing consent and liveness pipeline से। |
| Meeting Scribe | Existing speech/transcription and voice infrastructure | **Defer**: recording indicator, participant consent, local retention controls और explicit start/stop जरूरी। |
| IoT Genesis | No confirmed Home Assistant adapter in this integration branch | **Defer**: no smart-home control until explicit user-connected integration and per-device permissions exist. |
| Deep-Vocal / Voice Matrix | Existing voice synthesis and voice settings | **Reuse existing**: actor/celebrity voice imitation या unconsented voice cloning नहीं। |
| Weather / Flight / Price / Game / Media utilities | Existing assistant tools and app integrations may already cover these domains | **Audit before adding**: avoid duplicate providers and unsupported live-data claims. |

## Source-level risks found in ULTRON

1. Cerebro tokenizer का word regex केवल Latin letters/digits को tokenize करता है; Hindi/Devanagari recall के लिए यह पर्याप्त नहीं। इसके vectors corpus vocabulary के बदलने पर stale हो सकते हैं; encrypted-storage integration और migration भी अलग से चाहिए।
2. ULTRON Gesture Control का skin-colour segmentation lighting/background पर निर्भर है। इसे SHRADDHA के camera path में सीधे copy नहीं करना चाहिए।
3. Chronos README के कुछ performance/thermal दावे source में दिखे सीमित process/window/CPU-memory observations से सिद्ध नहीं होते। केवल implemented, measurable signals स्वीकार होंगे।
4. Prometheus/dynamic Python execution को बिना isolation, signature/trust policy और user approval के जोड़ना unsafe होगा।
5. ULTRON की desktop actions SHRADDHA के पहले से मौजूद per-session/per-action PC approval, E2E peer verification, replay guard और bounded file scope को bypass नहीं कर सकतीं।
6. Git Sentinel upstream implementation `git add -A`, `commit`, `push`, `pull`, `checkout` और `stash` जैसे state-changing commands चलाती है। इसे as-is copy नहीं करना; शुरुआती integration read-only status/diff/log तक सीमित रखनी होगी।

## Gesture Control: Android compatibility gate

SHRADDHA का current Android `minSdk = 26` है। Google की current MediaPipe Android setup guide `minSdk = 28` या उससे ऊपर बताती है। इसलिए सीधे `tasks-vision` जोड़ना या minimum Android version बढ़ाना स्वीकार नहीं किया गया है। पहले API 26/27-compatible on-device hand-landmark runtime/model का चयन, pinned dependency/model checksum और APK size/ABI validation जरूरी है।

Gesture prototype के acceptance gates:
- Camera केवल user के स्पष्ट Start action और Android camera permission के बाद चालू हो; visible notification/privacy indicator और स्पष्ट Stop control रहे।
- Inference local रहे; raw frames, landmarks या hand identity upload/persist न हों।
- Gesture तभी स्वीकार हो जब वही recognized gesture कई लगातार frames में confidence threshold और cooldown पार करे।
- Default off; पहले केवल harmless, reversible actions (जैसे media play/pause) की mapping; lock, payment, send, delete, file access या remote-control action gesture से न चले।
- Lighting, skin tone, left/right hand, occlusion, no-hand, false-positive, memory pressure और low-end device tests pass हों।
- API 26/27/34/35 तथा supported arm64/x86_64 builds verify हों; unsupported device पर graceful unavailable state दिखे।

## Integration architecture

```
Shraddha Main Brain
       |
Unified Command / Permission Gateway
       |
  Capability Registry
   |       |        |
Encrypted  Workspace  Opt-in Context
Knowledge  Profiles   Briefing
   |       |        |
Android app + paired Windows PC Companion
```

हर remote action मौजूदा authenticated peer session, local PC approval, exact-action confirmation, idempotency/replay protection और postcondition evidence से गुजरेगा। Android और Windows पर अलग-अलग platform adapters रहेंगे।

## Implementation order and status

- [x] Repositories, current open PRs, source trees और existing SHRADDHA foundations inspect किए।
- [x] ULTRON modules और SHRADDHA equivalents का प्रारंभिक mapping किया।
- [x] Cerebro: existing local knowledge graph के ऊपर Unicode Hindi/English semantic-style retrieval और unit tests जोड़े; encrypted graph में मौजूद user-controlled notes पर local-only search।
- [x] Cerebro: `PersistentKnowledgeGraph.search()` को encrypted graph load के ऊपर wire किया।
- [ ] Cerebro: UI/assistant retrieval call sites में wiring और Android instrumentation validation।
- [x] Workspace Matrix: `general`, `research`, `communications`, `social`, `creative` profiles; capability registry active profile की exact allowlist लागू करता है। Profiles केवल पहले से registered adapters को सीमित करते हैं; कोई नया OS permission/action नहीं देते।
- [x] Workspace Matrix: allowlist tests और public automation registry profile-gating tests।
- [x] Chronos-lite: PC companion के लिए user-approved one-shot read-only hardware briefing; clipboard, active-window title, process list, history या background watchdog नहीं।
- [x] Chronos-lite: PC Companion UI में अलग row पर explicit-consent `Chronos • One-time Workspace Briefing` button जोड़ा; cancel करने पर telemetry read नहीं होती।
- [x] Chronos-lite privacy tests; hardware data aggregate CPU/RAM/battery/GPU-availability fields तक सीमित।
- [x] ARM64 release APK/AAB build, release lint diagnostics, size report और artifact upload सफल (workflow run `51110446820`)।
- [ ] Gesture: API 26-compatible on-device hand-landmark runtime/model selection; implementation अभी शुरू नहीं हुई।
- [ ] Prometheus: isolated execution design; sandbox security gates पास होने तक disabled।
- [ ] Read-only Git Sentinel: repo-root confinement, no shell interpolation, bounded output/timeouts, no write/network Git commands और unit tests।
- [ ] एक consolidated Android unit/build + Windows companion test run; फिर API 34/35 emulator और physical-device validation।

## Verification boundary

GitHub source audit और branch-level CI/build results उपलब्ध हैं। अभी इस PR के लिए API 34/35 emulator instrumentation, camera gesture testing, paired Android↔Windows end-to-end और physical-device tests नहीं चले हैं। APK/AAB build success को device-level validation न माना जाए। Existing UI/voice PRs अलग और untouched हैं।
