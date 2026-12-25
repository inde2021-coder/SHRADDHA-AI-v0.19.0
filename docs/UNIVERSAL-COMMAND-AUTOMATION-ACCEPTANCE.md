# Universal Command Automation — Device Acceptance Checklist

This checklist is the final manual acceptance gate for Issue #131. CI results and physical-device/account results must be recorded separately. A passing emulator or mocked adapter test is not evidence that a real account action succeeded.

## Preconditions

- [ ] Install the APK built from the exact sandbox/PR commit under review.
- [ ] Use a physical OPPO handset running Android 15; record the exact model/build number.
- [ ] Enable Shraddha's Accessibility service and the separate live-screen planning consent.
- [ ] Pair the handset with the Windows PC companion built from the same commit.
- [ ] Grant only the Windows permissions required by the companion; keep local approval enabled.
- [ ] Use dedicated test accounts and test contacts/mailboxes. Never use a real customer, public post, payment method, or production recipient.
- [ ] Record app version, commit SHA, Android build, Windows version, companion package version, and test date.

## OPPO Android 15 — live UI automation

### WhatsApp one-to-one send
- [ ] Use a test contact whose displayed name is unique in the contact picker.
- [ ] Dictate an exact message and request a one-to-one send.
- [ ] Confirm the planner resolves the exact contact, enters only the dictated text, and presses the visible Send control without stopping at a draft.
- [ ] Verify the new outgoing message is visible in the same chat and the provider shows its sent state.
- [ ] Repeat the same command inside the deduplication window; verify it does not send a duplicate.
- [ ] Disconnect the network after dispatch but before verification; verify the result becomes UNCERTAIN and is not blindly resent.
- [ ] Verify ambiguous duplicate contacts, missing message text, group/broadcast recipients, and a wrong foreground app fail closed or ask for clarification.

### Instagram feed
- [ ] Open Instagram explicitly and use a dedicated test account.
- [ ] Request exactly three eligible Reels to be liked.
- [ ] Verify each Reel has a unique visible post context before its Like action.
- [ ] Verify the Like control changes to Unlike/Liked on each of exactly three distinct Reels.
- [ ] Verify the workflow stops at three and does not like a fourth item.
- [ ] Verify a missing/ambiguous post context, wrong foreground app, negated request, or count mismatch prevents execution.

### Email
- [ ] Use a dedicated test mailbox and a single test recipient.
- [ ] Dictate the exact subject/body and request Send.
- [ ] Verify the exact recipient and content before dispatch; verify the message appears in Sent after dispatch.
- [ ] Test reply/forward only with an explicitly selected source message and recipient.
- [ ] Verify attachments are limited to explicitly named/selected files and are not guessed.

### Browser and other supported apps
- [ ] Open a named website/app and verify the foreground target.
- [ ] Click one exact, unique visible control and verify a fresh postcondition.
- [ ] Type only user-provided text into the exact, non-sensitive editable field.
- [ ] Verify form fill alone does not submit; submit only after an explicit user instruction and required confirmation.
- [ ] Verify CAPTCHA, 2FA, account-security prompts, permission dialogs, and unsupported controls are handed back to the user rather than bypassed.

### Recovery and cancellation
- [ ] Cancel a multi-step workflow between steps; verify no later step is dispatched.
- [ ] Restart Shraddha with a RUNNING step in the journal; verify recovery marks it UNCERTAIN before new external actions are allowed.
- [ ] Verify uncertain sends/submits require reconciliation and are never automatically replayed.
- [ ] Verify repeated identical commands are deduplicated and retries remain bounded.
- [ ] Verify the Android Operator allows at most five external click/long-press actions per app in a rolling 60-second monotonic window, blocks the next one before dispatch, does not count navigation/typing/read-only actions, and does not rate-limit ordinary text such as “Would you like to continue?”.
- [ ] Verify the Windows companion caps action throughput at 30 actions per capability per rolling minute.

- [ ] Regression coverage: a Windows adapter failure after dispatch is reported as UNKNOWN (not a definitive rejection), and corrupt persisted browser receipts are downgraded to UNKNOWN without replay. Source/tests added; execution pending.

## Windows PC — companion acceptance

Source routing for an explicitly named PC command does not require the phone's Android Accessibility snapshot. The paired PC must still independently resolve each exact target through fresh UI Automation evidence and verify the postcondition.

- [ ] Pair the PC and OPPO device; verify the displayed peer identity and local approval flow.
- [ ] Launch an allowlisted app (for example Notepad) and verify the fresh target window title.
- [ ] Click one exact, unique UI Automation control and verify the expected new visible label in the same window.
- [ ] Type only user-provided text into the exact focused, non-sensitive field; verify the field value changed.
- [ ] Scroll a window containing exactly one visible vertical UIA scroll container; verify the requested new visible label appears after the scroll.
- [ ] Verify zero or multiple scrollable containers block scrolling without moving the pointer or guessing coordinates.
- [ ] Verify sensitive windows, password/payment/OTP controls, ambiguous targets, and unverified postconditions are blocked.
- [ ] Verify unsupported desktop actions (including any action not advertised by the adapter) return a clear capability error and do not dispatch.

### PC action journal recovery (operator-only)

If PC Companion reports interrupted actions, do not repeat the original command.

1. Close the running companion and open a terminal in the companion source directory.
2. Run `python shraddha_pc_companion.py --list-pc-action-recovery` to list uncertain sender/action IDs.
3. Inspect the real target application/device manually and determine whether that exact action completed or failed. If the outcome cannot be determined, leave it uncertain and do not reconcile it.
4. Preserve a local screenshot or other observation file (1 byte–5 MiB). The file must be reached without symbolic-link path components.
5. Only after personally inspecting the target, record the observed result:
   - `python shraddha_pc_companion.py --reconcile-pc-action SENDER_ID ACTION_ID --pc-action-outcome observed_completed --pc-action-evidence "C:\\path\\to\\evidence.png" --operator-confirmed-target-inspected`
   - Use `observed_failed` only when the target was inspected and the action did not complete.
6. Restart the companion and confirm startup health no longer reports that action as uncertain.

The stored SHA-256 proves only that the selected evidence file's bytes can be identified later. It does not independently prove the screenshot is authentic, current, or correctly interpreted. This command records a local operator attestation; it never retries or executes the original action. If the observation is ambiguous, preserve the uncertain journal and seek manual support instead.

## AKKPS duplicate-submit recovery

- [ ] Confirm the first Submit creates a content-free route lock before the click.
- [ ] Simulate a timeout, page navigation, network failure, WebView renderer loss, and PC process restart; confirm the same route stays locked and no second Submit is sent.
- [ ] Verify a response without an approved-origin successful write and record ID remains uncertain.
- [ ] Open the AKKPS record list and inspect the previous record manually. Only then use the explicit “Unlock after record review” control / exact operator acknowledgement to unlock that route.
- [ ] Confirm a verified response is also locked against accidental duplicate creation until manual review acknowledges the previous record.

## App and website profiles
- [ ] Save an app-scoped workflow profile, switch foreground apps, and verify only the exact matching package profile is considered.
- [ ] Save named website profiles from the visible browser workspace and switch between two HTTPS origins.
- [ ] Verify saved website profiles retain only the name and safe HTTPS origin/path; query strings, fragments, credentials and form values must not be stored or restored.
- [ ] Verify opening a website profile re-runs HTTPS validation and public-IP pinning for the selected host.

## In-app recovery UI
- [ ] Open Settings → Universal Command Automation → Task Recovery & Verification.
- [ ] Verify queued/ambiguous voice actions and unverified side-effect success acknowledgements are shown as UNCERTAIN and never auto-replayed.
- [ ] Verify read-only status/list/screen-inspection tools may complete without manual side-effect reconciliation, while message/send/publish/device mutation acknowledgements remain verification-pending until independently checked.
- [ ] Inspect the target app, then mark the action complete; verify both command and voice journals reconcile.
- [ ] Inspect a test action that did not occur, mark it not executed, and verify it becomes BLOCKED without dispatching a retry.
- [ ] Verify interrupted Android and Windows workflows appear with the correct target package/device and offer resume/retry only after explicit user attestation.
- [ ] Verify cancelling pending steps does not alter an already RUNNING/UNCERTAIN side effect.

## Security and audit checks

- [ ] Payment, purchase, destructive deletion, public/mass publishing, and other high-impact actions require the applicable explicit approval.
- [ ] No password, OTP, PIN, message body, contact identifier, cookie, or secret is written to the execution journal or ordinary logs.
- [ ] A click/transport acknowledgement alone never produces VERIFIED.
- [ ] Every VERIFIED result is bound to the same command/action and a fresh post-dispatch observation.
- [ ] Confirm no Firebase project, production rules, credentials, or live data were changed during this acceptance run.

## Results record

| Test area | Result | Evidence reference | Notes |
|---|---|---|---|
| OPPO Android 15 — Accessibility and permissions | NOT RUN — physical device required | | |
| WhatsApp — test contact send and sent-state verification | NOT RUN — sanctioned test account required | | |
| Instagram — exactly three Reels | NOT RUN — sanctioned test account required | | |
| Email — send and Sent-folder verification | NOT RUN — test mailbox required | | |
| Browser — click/type/postcondition | NOT RUN — physical account/browser required | | |
| Windows PC — app launch, UIA click/type/scroll | NOT RUN — physical PC required | | |
| Cancellation, recovery, duplicate protection | NOT RUN — physical paired-device test required | | |
| AKKPS submit lock / manual review | SOURCE IMPLEMENTED — CI pending; live portal acceptance NOT RUN | | Content-free route journal; explicit manual unlock required |

## Current evidence boundary

GitHub unit tests, Android emulator instrumentation, Android APK/AAB builds, Windows source tests, and Windows EXE packaging are CI evidence only. They do not establish physical OPPO Android 15 acceptance, physical Windows PC acceptance, or successful WhatsApp/Instagram/email actions on live accounts. Keep those results marked NOT RUN until the checks above are executed with sanctioned test accounts and the evidence is recorded.
