# ULTRON → SHRADDHA integration audit (Hindi)

**स्थिति:** प्रारंभिक source audit; यह पूर्ण runtime integration या feature-complete होने का दावा नहीं है।  
**Target:** SHRADDHA v0.19.0  
**Upstream:** AbuZar-Ansarii/Ultron (read-only source)

## मुख्य निष्कर्ष

ULTRON के कई विचार SHRADDHA में पहले से मौजूद हैं। इसलिए पूरे ULTRON को दूसरी बार जोड़ना duplicate code, conflicting permissions और Windows/Android regressions पैदा कर सकता है। Integration का लक्ष्य उपयोगी capability को SHRADDHA के मौजूदा Main Brain, encrypted storage, Universal Command Gateway और paired PC companion के भीतर लाना है।

## Capability mapping

| ULTRON capability | SHRADDHA में मौजूदा आधार | निर्णय |
|---|---|---|
| Cerebro semantic knowledge graph | `KnowledgeGraph`, `KnowledgeGraphCodec`, `UnifiedMemoryRepository`, encrypted feature store | **Enhance**: existing encrypted graph के ऊपर multilingual semantic retrieval जोड़ना; दूसरा SQLite/plaintext memory store नहीं बनाना। |
| Workspace Matrix presets | `ProjectWorkspace`, PC companion capability registry, universal workflow planner | **Adapt**: context/workspace profiles को existing allowlisted capability registry से जोड़ना; unrestricted desktop modes नहीं। |
| Chronos context monitor | `AndroidHealthSupervisor`, scheduler/WorkManager, PC companion workflow context | **Adapt**: opt-in, read-only context/health signals; hidden surveillance, fatigue diagnosis या unsupported thermal/GPU claims नहीं। |
| Gesture Control | Android vision/CameraX infrastructure मौजूद; ULTRON में OpenCV skin-colour heuristic | **Selective rebuild**: optional, visible camera permission, on-device processing और explicit gesture mapping; ULTRON का skin-colour heuristic copy नहीं करना। |
| Prometheus dynamic Python action synthesis | SHRADDHA Universal Command/Workflow systems और approval journals | **Defer / sandbox only**: generated code production host पर execute नहीं होगा; isolated, resource-limited, reviewed sandbox और explicit approval आवश्यक। |
| Dynamic action loader | SHRADDHA capability registry + command protocol + workflow engine | **Do not duplicate**: existing registry/protocol ही single execution gateway रहेगा। |

## Source-level risks found in ULTRON

1. Cerebro tokenizer का word regex केवल Latin letters/digits को tokenize करता है; Hindi/Devanagari recall के लिए यह पर्याप्त नहीं। इसके vectors corpus vocabulary के बदलने पर stale हो सकते हैं; encrypted-storage integration और migration भी अलग से चाहिए।
2. ULTRON Gesture Control का skin-colour segmentation lighting/background पर निर्भर है। इसे SHRADDHA के camera path में सीधे copy नहीं करना चाहिए।
3. Chronos README के कुछ performance/thermal दावे source में दिखे सीमित process/window/CPU-memory observations से सिद्ध नहीं होते। केवल implemented, measurable signals स्वीकार होंगे।
4. Prometheus/dynamic Python execution को बिना isolation, signature/trust policy और user approval के जोड़ना unsafe होगा।
5. ULTRON की desktop actions SHRADDHA के पहले से मौजूद per-session/per-action PC approval, E2E peer verification, replay guard और bounded file scope को bypass नहीं कर सकतीं।

## Integration architecture

```
Shraddha Main Brain
       |
Unified Command / Permission Gateway
       |
  Capability Registry
   |       |        |
Encrypted  Workspace  Opt-in Context
Knowledge  Profiles   Monitor
   |       |        |
Android app + paired Windows PC Companion
```

हर remote action मौजूदा authenticated peer session, local PC approval, exact-action confirmation, idempotency/replay protection और postcondition evidence से गुजरेगा। Android और Windows पर अलग-अलग platform adapters रहेंगे।

## Implementation order

- [x] Repositories, current open PRs, source trees और existing SHRADDHA foundations inspect किए।
- [x] ULTRON modules और SHRADDHA equivalents का प्रारंभिक mapping किया।
- [x] Cerebro: existing local knowledge graph के ऊपर Unicode Hindi/English semantic-style retrieval और unit tests जोड़े; encrypted graph में मौजूद user-controlled notes पर local-only search।
- [x] Cerebro: `PersistentKnowledgeGraph.search()` को encrypted graph load के ऊपर wire किया।
- [ ] Cerebro: UI/assistant retrieval call sites में wiring और Android CI validation।
- [x] Workspace Matrix: `general`, `research`, `communications`, `social`, `creative` profiles; capability registry अब active profile की exact allowlist लागू करता है। Profiles केवल पहले से registered adapters को सीमित करते हैं; कोई नया OS permission/action नहीं देते।
- [x] Workspace Matrix: allowlist tests जोड़े और Branch CI में targeted test step जोड़ा; public automation registry पर profile gating का test भी जोड़ा।
- [x] Chronos-lite: PC companion के लिए user-approved one-shot read-only hardware briefing जोड़ा; clipboard, active-window title, process list, history या background watchdog नहीं।
- [x] Chronos-lite privacy tests जोड़े; hardware data केवल aggregate CPU/RAM/battery/GPU-availability fields तक सीमित।
- [ ] Gesture: consent-based Android prototype, false-positive/lighting tests; default off।
- [ ] Prometheus: isolated execution design; sandbox security gates पास होने तक disabled। Arbitrary generated Python को Windows companion process में execute नहीं किया जाएगा।
- [ ] एक consolidated Android unit/build + Windows companion test run; फिर device-level validation।

## Verification boundary

इस audit में GitHub source पढ़ा गया है। अभी कोई Android APK build, Windows runtime test, camera gesture test या end-to-end paired-device test नहीं चला है। इस दस्तावेज़ को उन tests का प्रमाण न माना जाए। Existing UI/voice PRs को इस integration PR में शामिल या merge नहीं किया गया है।
