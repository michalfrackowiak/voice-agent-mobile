# **Roadmap: Refactor Hotel Voice Agent into a Standalone Android Application**

## Progress log

Deployment/release tasks are intentionally omitted from execution.

- [x] **Phase 0 — Technical feasibility and existing application audit** (2026-11-22): audited `hotel-voice-agent`; ported Telecom, shell helper and call-audio engine into `android/` with server dependencies removed; replaced the media WebSocket with an authenticated loopback PCM channel; added a Phase 0 tone agent and framing tests. Device two-way call test still required.
- [x] **Phase 1 — Remove server dependencies** (2026-11-22): removed all remaining gateway/QR/protocol XML and classes, renamed the app package to `com.voiceagent.mobile`, introduced `VoiceAgentEvent`/`VoiceAgentEventBus`, `LocalCallSessionManager`, and wired call lifecycle events into the on-device agent. Added an event-bus test.
- [x] **Phase 2 — Offline speech recognition** (2026-11-22): added `SttEngine` abstraction with a Vosk 0.3.75 implementation, energy-based VAD, model install/download manager, and `RecognitionPipeline` that emits `TranscriptReceived` events. Added VAD unit tests and setup UI controls for PL/EN and model install. Model files are not bundled; real-device accuracy testing is still required.
- [x] **Phase 3 — Booking parser and conversational engine** (2026-11-22): added PL/EN number, language, text and date parsers; slot extraction with per-field confidence; validation and session updates; deterministic `BookingStateMachine`, PL/EN prompts, explicit verbal confirmation, human fallback, and `BookingAgent` wired to transcript/response events. Added parser and state-machine tests. Gradle execution is still blocked by the missing Android SDK, and STT/field accuracy still needs real-call testing.
- [x] **Phase 4 — Speech synthesis** (2026-11-22): added a pluggable `TtsEngine` layer with prerecorded WAV, offline Android TTS, optional LAN TTS, a Sherpa/Piper seam and a silent provider; added a WAV decoder, PCM resampler, paced 20 ms playback, barge-in detection, a PL/EN phrase catalog, provider fallback/timeouts/caching and an event-bus router wired to the local PCM channel. Added TTS pipeline tests and recording-template docs. Gradle and real-device verification remain blocked by the missing Android SDK; recordings and offline voices must still be installed on-device.
- [x] **Phase 5 — SQLite and booking persistence** (2026-11-22): added a Room 2.6.1 database with KSP schema export, call-session/booking/inventory/history entities and DAOs, seeded room inventory, atomic capacity reservation, unique `VA-<date>-<8HEX>` references, explicit status transitions, a commit-once event-bus coordinator and local CSV/backup export with VBACKUP1 restore. Added persistence core/coordinator unit tests and `docs/persistence.md`. Gradle, Room KSP compilation and real-device verification remain blocked by the missing Android SDK.
- [x] **Phase 6 — Admin panel** (2026-11-22): added a Jetpack Compose/Material 3 admin console with dashboard, hotel profile, room inventory editing, booking/call review and cancellation, PL/EN language, dialogue retry limit, offline STT selection, TTS configuration, local Vosk model management, diagnostics log with live status, and local PIN/biometric gating. Settings remain on-device and reconfigure the running agent without a restart. Added PIN/digest and store-default tests plus `docs/admin-panel.md`. Gradle/Compose compilation and device verification remain blocked by the missing Android SDK.
- [x] **Phase 7 — Production hardening (non-deployment items)** (2026-11-22): added bounded shell-helper watchdog/recovery, loopback-vs-Wi-Fi start policy, `VCALL1` call snapshot with process-restart recovery and commit-once guard, corrupt-database quarantine/rebuild, offline-engine warmup/reset/low-memory release, `VBACKUP2` AES-GCM encrypted backups with passphrase UI, and `docs/production-hardening.md` with manual network/helper/TTS/database/memory/device checklists. Added `Phase7HardeningTest.kt` for the pure policies and codecs. Release APK/AAB, installation/publishing docs and on-device execution remain out of scope (no SDK/device in this environment); deployment tasks are intentionally omitted.
- [x] **Build toolchain and compilation verification** (2026-11-22): installed a local toolchain (Temurin JDK 21, Gradle 8.13, Android command-line tools with SDK platform `android-36.1`, build-tools `36.1.0` and platform-tools), accepted SDK licenses and generated the Gradle wrapper (`gradlew.bat`, `gradle/wrapper/`). `:app:testDebugUnitTest` now passes 39/39 tests and `:app:assembleDebug` builds `app-debug.apk` successfully, confirming Kotlin/Compose compilation, Room KSP code generation and resource packaging. Real compilation exposed and fixed: missing Material 3 opt-in, an unresolved `takeLast`, `LocalDate`→`String` booking date mapping, an invalid `Unit.parent` access, and a lost cached-TTS status suffix; four incorrect test expectations were corrected (CSV trailing newline, WAVE_FORMAT_EXTENSIBLE subformat tag, linear-resampler output and VAD speech debounce). `gradlew.bat :app:testDebugUnitTest` and `gradlew.bat :app:assembleDebug` now work directly from `android/` without setting environment variables (machine-local `android/local.properties` and user-level `~/.gradle/gradle.properties` point at the SDK and JDK 21). No APK/AAB was installed or deployed; real-device call, audio and model testing remain manual checklists.
- [x] **Static analysis (Android lint) and fix pass** (2026-11-22): ran `gradlew.bat :app:lintDebug`; fixed both reported errors — replaced the hidden `AudioManager.getDevicesStatic()` reflection in `CallAudioEngine` with the public `getDevices()` API (blocked on targetSdk 35) and declared `android.hardware.telephony` as `required="false"` in the manifest. Also replaced `@TargetApi` with `@RequiresApi` in `ShellRuntime`, and added justified suppressions for the intentional application-context singleton (`RecognitionPipeline`) and shell-process hidden-API reflection. Lint now reports 0 errors; the remaining 69 warnings are style, pinned-version, or third-party-library notices. Re-ran `:app:testDebugUnitTest` (39/39) and `:app:assembleDebug` successfully. No deploy performed.
- [x] **Manifest and resource cleanup** (2026-11-22): added a launcher icon (adaptive icon with monochrome layer), an explicit `<queries>` entry for Wireless debugging settings, and both `dataExtractionRules` and `fullBackupContent` rules that keep all booking data on-device. Removed dead legacy styles/drawables/colors from the gateway era and two obsolete pre-API-30 SDK guards. `:app:lintDebug` now reports 0 errors and 55 warnings (KTX/i18n style, pinned dependency versions and third-party notices); `:app:testDebugUnitTest` (39/39) and `:app:assembleDebug` still pass. No deploy performed.
- [x] **Lint warning cleanup: KTX and localization** (2026-11-22): converted all `SharedPreferences.edit()` chains in `AppPreferences`, `CallRecoveryStore`, `ShellClient` and `ShellLauncher` to the `androidx.core.content.edit` KTX lambda, and the keypad toggle in `InCallActivity` to `View.isVisible`. Moved all user-facing strings in both activities and `activity_in_call.xml` into `values/strings.xml` with format arguments, and fixed a mojibake "Callingâ€¦" label plus stale "gateway" wording in the in-call UI. `:app:lintDebug` reports 0 errors and 16 warnings (all intentional version pins, third-party trust-manager notices and the target-API choice); `:app:testDebugUnitTest` (39/39) and `:app:assembleDebug` pass. No deploy performed.
- [x] **Language-aware numeric date parsing and regression tests** (2026-11-22): fixed a real bug where `DateParser.parse()` accepted a `language` argument but ignored it, so ambiguous numeric dates such as `03/04/2027` were always read day-first. Threaded the language through `parseRange`, `parseDatePhrase` and `findDates`; ambiguous dates now follow PL day/month or EN month/day order, while unambiguous values (e.g. `25/03`) are handled correctly under either hint. Also stopped `findDates` from overwriting the invalid-day clamping confidence penalty. Added `DateParserTest.kt` with 8 cases covering language disambiguation, year rollover, bare days in ranges, conflicting night counts, departure-before-arrival correction, nights-only derivation and day clamping. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 47/47; `:app:assembleDebug` passes. No deploy performed.
- [x] **Hyphenated date normalisation fix** (2026-11-22): `DateParser` already accepted `-` as a numeric-date separator, but `TextNormalizer` and `MapNumberParser` stripped every hyphen before parsing, so spoken forms like `12-05-2027` silently lost their dates. Added `splitNonNumericHyphens()` which preserves digit-to-digit separators while still splitting spoken compounds (`twenty-one` -> `21`), and allowed `-` through the normaliser's allowed-character filter. Added regression tests at the number-parser and full `BookingTextParser` levels for PL and EN. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 49/49; `:app:assembleDebug` passes. No deploy performed.
- [x] **Slot correction consistency fix** (2026-11-22): `BookingSessionUpdater` appended `childAges` and `specialRequests` across utterances, so a caller correcting "child aged 5" to "child aged 7" ended up with both ages committed. Empty lists now mean "not mentioned" and leave the previous value untouched, while non-empty lists replace it; a changed child count also clears ages from the previous count. Added a `SlotValidator` guard rejecting more child ages than children, plus `SlotCorrectionTest.kt` (4 cases). `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 53/53; `:app:assembleDebug` passes. No deploy performed.
- [x] **Validation and backup test polish** (2026-11-22): made the PL/EN `INVALID_CHILD_AGE` prompt accurate for the new "more ages than children" case, strengthened the secure-backup wrong-passphrase assertion to require an actual failure, and added a ciphertext-tampering regression test to verify AES-GCM tamper evidence. Removed a stale Phase 0 port comment from `build.gradle.kts`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 54/54; `:app:assembleDebug` passes. No deploy performed.
- [x] **TTS warmup after admin reconfiguration** (2026-11-22): the initial `onCreate()` path warmed fixed prompt recordings, but replacing the TTS router from the admin panel left the new router's cache empty, and changing the agent language left prompts for the new language unwarmed. Added `VoiceAgentApplication.warmUpTts()`, called it after TTS reconfiguration and language changes, and reused it during startup. Added a regression test confirming cache keys are language-specific, so the new language must be warmed separately. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 55/55; `:app:assembleDebug` passes. No deploy performed.
- [x] **Call recovery snapshot ordering fix** (2026-11-22): `CallRecoveryCoordinator` saved a snapshot on `CallStarted` before `BookingAgent` reset the session, so a new call could briefly inherit the previous call's guest details if the process died before the greeting response. Removed that premature snapshot and rely on the greeting `ResponseGenerated`, which is emitted after the reset in the same event dispatch. Introduced `CallRecoverySnapshotStore` so the coordinator is pure-JVM testable, removed the unused `AppPreferences` dependency, and added `CallRecoveryCoordinatorTest.kt` (2 cases) covering fresh-session ordering and recovered/ended snapshots. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 57/57; `:app:assembleDebug` passes. No deploy performed.
- [x] **Phone extraction minimum-length fix** (2026-11-22): `BookingEntityExtractor` accepted any 7–15-digit sequence as a phone number, so an 8-digit date-like sequence such as `12 05 2027` could be read back as a fabricated contact number. Phone candidates now require 9–15 digits, matching realistic PL/EN contact numbers while still allowing anchored and loose nine-digit numbers. Added PL/EN regression tests for date-like sequences and a positive test for `600 100 200`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 59/59; `:app:assembleDebug` passes. No deploy performed.
- [x] **Negated confirmation detection fix** (2026-11-22): `BookingIntentDetector.confirmation()` saw both the positive marker `correct` and the negative phrase `not correct`, so clear refusals were downgraded to `UNKNOWN`; the same applied to `nie potwierdzam`. A longer positive/negative phrase now wins only when it contains the shorter one, while independent conflicting answers (`yes no`) and corrections remain `UNKNOWN`. Added `BookingIntentDetectorTest.kt` with 3 cases for negations, positives and contradictions. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 62/62; `:app:assembleDebug` passes. No deploy performed.
- [x] **Terminal session guard for empty transcripts** (2026-11-22): `BookingStateMachine.handle()` checked blank text before terminal states, so an empty STT result after `COMPLETED` could increment retry attempts and, at the limit, flip the session to `HUMAN_TAKEOVER` with `confirmed = false`. Moved the `COMPLETED`/`HUMAN_TAKEOVER` guard to the start of `handle()` so terminal sessions always return their closing response. Added a regression test covering a completed session at the retry limit and a human-takeover session. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 63/63; `:app:assembleDebug` passes. No deploy performed.
- [x] **Confirmation readback pluralisation** (2026-11-22): the PL/EN confirmation readback always used plural/genitive nouns, so a one-night/single-guest booking was spoken as `1 nights`, `1 dzieci`, `1 pokoi`. Added count-aware noun forms for nights, adults, children and rooms in both languages, including Polish paucal/genitive rules, and corrected the Polish minimum-stay prompt to `jedna noc`. Added `ConversationPromptsTest.kt` with 3 cases. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 66/66; `:app:assembleDebug` passes. No deploy performed.
- [x] **Call capture loop robustness** (2026-11-22): the shell-side `CallAudioEngine.captureLoop()` treated any non-positive `AudioRecord.read()` as fatal, so a transient zero-byte read could silently stop caller audio for the rest of the call; it also busy-spun while the PCM socket was reconnecting. Zero-byte reads now back off briefly and retry, only negative errors end capture, and a missing PCM output sleeps briefly between discarded frames. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 66/66; `:app:assembleDebug` passes. Real-device two-way audio remains a manual checklist item. No deploy performed.
- [x] **Local settings boundary validation** (2026-11-22): `AppPreferences` clamped only the retry count, so stale or hand-edited values could feed an out-of-range TTS timeout or unsupported language/provider into the speech engines. Added pure `PreferenceValues` rules used by both getters and setters, normalized persisted language/engine/provider strings, bounded timeout and attempt values, and made admin status messages report the stored values. Added `PreferenceValuesTest.kt` with 3 cases. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 69/69; `:app:assembleDebug` passes. No deploy performed.
- [x] **Admin PIN attempt lockout** (2026-11-22): the offline admin PIN gate accepted unlimited guesses. Added a pure `PinAttemptPolicy` (5 failures -> 30 s lockout), persisted failure/lock state through `AppPreferences`, reset it when the PIN is configured, changed or cleared, and made the unlock screen show the remaining time and disable the button while locked. Added policy regression coverage to `AdminPanelTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 70/70; `:app:assembleDebug` passes. No deploy performed.
- [x] **Protect default room inventory type** (2026-11-22): the admin panel allowed deleting the `standard` room type when it had no reservations, but `RoomInventoryAllocator.effectiveType()` falls back to `standard` for bookings that do not name a type, so later commits would fail with an unknown room type. Added `RoomInventoryAllocator.canRemove()`, enforced it in `BookingRepository.removeRoomType()`, disabled the Remove button for the default type, and normalized update/remove lookups through `effectiveType()`. Extended `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 70/70; `:app:assembleDebug` passes. No deploy performed.
- [x] **CSV formula injection guard** (2026-11-22): exported CSV cells were escaped for delimiters but caller-controlled text beginning with `=`, `+`, `-`, `@`, tab or carriage return could be interpreted as a spreadsheet formula when staff opened the export. `BookingCsvExporter` now prefixes such string cells with an apostrophe while leaving numeric fields untouched. Added a regression case to `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 71/71; `:app:assembleDebug` passes. No deploy performed.
- [x] **PCM handshake connection hardening** (2026-11-22): `LocalPcmChannel` installed a socket as the active audio output before validating its token, so any loopback connection could clear the output; stale/replaced connections also emitted a disconnect and triggered helper recovery. The active connection and output are now installed only after a successful handshake, the previous socket is closed explicitly, and stale or rejected connections no longer report a disconnect. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 71/71; `:app:assembleDebug` passes. Real-device two-way audio remains a manual checklist item. No deploy performed.
- [x] **Inventory capacity status consistency** (2026-11-22): admin capacity changes were silently clamped to the reserved count but the status message reported the requested number. Added `RoomInventoryAllocator.effectiveCapacity()`, used it in `BookingRepository`, and made admin messages report the normalized room type and stored capacity (including a clearer default-type removal message). Extended `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 71/71; `:app:assembleDebug` passes. No deploy performed.
- [x] **Recovered call stays in recovery mode** (2026-11-22): `VoiceAgentInCallService` passed the `recovered` flag only to the initial audio sync. If Telecom reported RINGING first and ACTIVE later, the callback routed the call as new and reset the restored dialogue. The service now tracks recovered call IDs for their lifetime, uses that flag for every state change, and clears it when the call is removed. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 71/71; `:app:assembleDebug` passes. Real-device process-recovery testing remains a manual checklist item. No deploy performed.
- [x] **Phone length rules unified** (2026-11-22): the earlier extraction fix required 9–15 phone digits, but `SlotValidator` still accepted 7–15, so a restored or stale 8-digit number could pass validation. Added shared `PhoneRules`, used it in both `BookingEntityExtractor` and `SlotValidator`, and added `SlotValidatorTest.kt` covering short, valid and overlong numbers. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 72/72; `:app:assembleDebug` passes. No deploy performed.
- [x] **Negated confirmation detection** (2026-11-22): phrases such as "not confirmed", "not okay", "do not confirm" and "nie zgadzam sie" contained a positive marker without a recognized negation phrase, so they could be classified as YES and finalize a booking. `BookingIntentDetector` now detects positive markers preceded by adjacent English/Polish negation and treats them as NO, while independent "yes no" conflicts and correction markers remain UNKNOWN. Extended `BookingIntentDetectorTest.kt` and added a `BookingStateMachineTest.kt` regression proving a negated reply does not complete a valid booking. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 74/74; `:app:assembleDebug` passes. No deploy performed.
- [x] **Child ages included in confirmation readback** (2026-11-22): child ages were validated and stored but absent from the spoken confirmation, so a caller could approve a reservation whose ages differed from the saved details. `ConversationPrompts.readback()` now includes collected ages in Polish and English, with a regression in `ConversationPromptsTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 75/75; `:app:assembleDebug` passes. No deploy performed.
- [x] **Vosk engine thread safety** (2026-11-22): `RecognitionPipeline` initializes, resets and releases Vosk on its worker while PCM callbacks call `acceptPcm()` on the audio thread; `VoskSttEngine` had unsynchronized mutable recognizer state, so a language change or low-memory release during active audio could race. All engine state access is now synchronized, and the `SttEngine` contract documents the thread-safety requirement. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 75/75; `:app:assembleDebug` passes. Real-device language-switch and low-memory testing remains a manual checklist item. No deploy performed.
- [x] **Retry transient booking commit failures** (2026-11-22): `BookingPersistenceCoordinator` latched `commitAttempted` before calling the store, so a transient `CommitResult.Failed` (for example a locked database) permanently dropped a confirmed booking even though terminal sessions continue producing closing responses. The latch now remains false on `Failed` and is set only for `Stored`/`Rejected`; `Failed` leaves the Room transaction rolled back and lets a later terminal response retry. Added a queued-result regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 76/76; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve active calls when changing dialogue settings** (2026-11-22): applying the admin retry limit detached and replaced `BookingAgent`, resetting an in-flight call to `GREETING`, losing its `callId` and slots, and causing a later confirmation to be rejected as having no call id. `BookingStateMachine` now supports a live retry-limit update, `BookingAgent.setMaxAttempts()` applies it under the agent lock, and `VoiceAgentApplication.reconfigureBookingAgent()` updates the running machine instead of rebuilding it. Added `BookingAgentTest.kt` regressions covering session preservation, the new threshold, and completion after the change. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 78/78; `:app:assembleDebug` passes. No deploy performed.
- [x] **Resume STT after mid-call reconfiguration** (2026-11-22): changing the language or STT engine from the admin panel called `RecognitionPipeline.reconfigure()`, which set `active = false` and never restored it; all later caller audio was ignored until the next call. The pipeline now tracks the call independently of the listening flag, resumes `start()` after a reconfiguration when a call is in progress, and serializes start/stop/reconfigure so a simultaneous `CallEnded` cannot leave recognition active. This also lets a call that started with disabled/missing STT begin listening when a valid model is selected. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 78/78; `:app:assembleDebug` passes. Real-device mid-call settings changes remain a manual checklist item. No deploy performed.
- [x] **Claim call audio before helper startup** (2026-11-22): `CallAudioBridge.route()` set `activeCallId` only after the blocking shell-helper launch, so a failed launch left the watchdog with no call to retry, and a call that ended during launch was later routed anyway because `onCallEnded()` saw no active call. The call ID is now claimed before enqueueing, and the worker rechecks it both before and after `ensureRunning()` so ended calls are abandoned and failed launches remain tracked for bounded recovery. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 78/78; `:app:assembleDebug` passes. Real-device helper recovery remains a manual checklist item. No deploy performed.
- [x] **Restore STT after low-memory release during a call** (2026-11-22): `RecognitionPipeline.trimMemory(RELEASE_ENGINES)` set `active = false` and released the Vosk model but never restarted it, so a critical trim during a live call silently dropped every later utterance until another call or admin STT change. The release branch now resumes `start()` when a call is in progress; the queued release still runs first on the single worker. `trimMemory()` is serialized with call start/stop/reconfiguration so a simultaneous `CallEnded` cannot leave recognition active. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 78/78; `:app:assembleDebug` passes. Real-device low-memory testing remains a manual checklist item. No deploy performed.
- [x] **Parse adjacent compact numeric dates** (2026-11-22): `DateParser.makeDate()` assigned every match a fabricated seven-character span, so in `12/07-15/07` the first five-character date overlapped the second and the overlap filter discarded the departure date, leaving the dialogue unable to complete such a booking. `makeDate()` now accepts the real regex span and the month/day/numeric loops pass `match.range.last`; the legacy default is kept for bare-day range handling. Added a regression in `DateParserTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 79/79; `:app:assembleDebug` passes. No deploy performed.
- [x] **Initialize TTS engines per language** (2026-11-22): `TtsOutputRouter` tracked initialization by engine ID only, so after an admin language change a dynamic English readback reused the already-initialized Polish voice while the phrase cache correctly used a language-aware key. Initialization is now keyed by engine and language through a shared `ensureInitialized()` helper used by warm-up and rendering, with the set still cleared on engine release. Added a regression in `TtsPipelineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 80/80; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reuse saved call ID after process death** (2026-11-22): after an Android process restart, `CallRegistry` generated a fresh random ID for the Telecom-redelivered call, so the `VCALL1` snapshot never matched; the agent re-greeted, reset `commitAttempted`, and a later confirmation could insert a second booking and reserve inventory twice. `RecoveryCallMatcher` now reuses the saved call ID when the redelivered call's number, direction and snapshot age match, and `CallRegistry.register()` accepts that preferred ID while still rejecting collisions with live calls. Added `RecoveryCallMatcherTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 84/84; `:app:assembleDebug` passes. Real-device process-recovery testing remains a manual checklist item. No deploy performed.
- [x] **Discard stale queued TTS at call boundaries** (2026-11-22): a `ResponseGenerated` task queued before hangup could run after `CallEnded`, reset the cancellation flag and stream the previous call's response into the next call. `TtsOutputRouter` now captures a generation token when speech is scheduled, increments it on call start/stop, checks it before and during rendering, and includes it in the playback cancellation predicate so stale work is discarded without clearing the newer call's state. Added a blocking-engine regression in `TtsPipelineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 85/85; `:app:assembleDebug` passes. No deploy performed.
- [x] **Final commit retry on hangup** (2026-11-22): the transient commit retry only ran from a later `ResponseGenerated`, so a caller who confirmed and immediately hung up after a `CommitResult.Failed` lost the booking. `BookingPersistenceCoordinator.CallEnded` now makes one final commit attempt for a confirmed `COMPLETED` session when no previous attempt succeeded, still closes the call row even if that attempt throws, and preserves the commit status instead of overwriting it. Added regressions for retry-on-hangup and no duplicate commit. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 87/87; `:app:assembleDebug` passes. No deploy performed.
- [x] **Refusal with cancellation wording stays in the flow** (2026-11-22): at the confirmation prompt, "No, cancel that." was classified both as an explicit `NO` and as `CANCELLATION`; the state machine checked the intent first and handed the call to a human instead of treating it as a normal correction. Unsupported-intent takeover is now skipped when a `CONFIRMATION` reply is an explicit refusal, so the normal confirmation handler returns to `DATES`. Added a regression in `BookingStateMachineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 88/88; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard call-audio recovery against ended calls** (2026-11-22): `CallAudioBridge.recover()` runs on the single bridge worker and can block on backoff sleep and `ShellLauncher.ensureRunning()`; `onCallEnded()` clears `activeCallId` immediately but its channel/helper cleanup is queued behind that recovery work. Recovery now rechecks `activeCallId` after the sleep and before restarting the PCM channel/shell routing on the `Running` path, preventing stale audio rerouting for a call that already ended. No unit test added because `CallAudioBridge` is an Android `object` tightly coupled to executors, `Thread.sleep`, shell/PCM helpers, and diagnostics; a feasible test would require an invasive seam. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 88/88; `:app:assembleDebug` passes. No deploy performed.
- [x] **Scope terminal commit marker to call ID** (2026-11-22): `BookingPersistenceCoordinator` reset `commitAttempted` on the event thread in `CallStarted`, so a stale worker commit from the previous call could run after the reset, set the marker true, and cause the next confirmed call's terminal response to skip persistence. The marker is now call-scoped (`terminalCommitCallId`), `CallEnded` retry decisions use the call ID, and `persistResponse` also checks `store.hasCommittedCall(callId)` as a DB durability guard before committing. Added a blocked-commit regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 89/89; `:app:assembleDebug` passes. No deploy performed.
- [x] **Synchronize voice activity detector state** (2026-11-22): `VoiceActivityDetector.accept()` runs on the PCM/event thread while `reset()` is called from worker/event/admin paths during STT start, stop, reconfigure, and low-memory release, creating a data race on `inSpeech`/speech/silence counters that could miss utterance boundaries. `accept()` and `reset()` are now `@Synchronized`, and a concurrency smoke test was added in `VoiceActivityDetectorTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 90/90; `:app:assembleDebug` passes. No deploy performed.
- [x] **Buffer agent PCM until shell handshake completes** (2026-11-22): `CallStarted`/`CallRecovered` are emitted before call audio routing completes, so a fast/cached initial greeting could be synthesized before the shell helper connected to `LocalPcmChannel`; `sendAgentPcm()` previously dropped frames when no output was installed. `LocalPcmChannel` now buffers bounded agent PCM/CLEAR frames while running without an output, flushes them under `writeLock` after a successful handshake, and clears them on stop. Added `PendingPcmBufferTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 93/93; `:app:assembleDebug` passes. No deploy performed.
- [x] **Contain call-audio route/recovery exceptions** (2026-11-22): `CallAudioBridge.route()` claimed `activeCallId` before async setup; if `LocalPcmChannel.start()` or shell start threw, the exception escaped the worker runnable, leaving the call marked active but unrouted and skipping future same-call routes while the healthy-helper watchdog would not repair it. Route failures are now caught, recorded, and trigger recovery when the call is still active; recovery attempts also catch per-attempt exceptions and re-evaluate the bounded failure policy instead of escaping the recovery task. No unit test added because `CallAudioBridge` is an Android `object` tightly coupled to shell/PCM/diagnostics executors. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 93/93; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make call-audio recovery gate call-aware** (2026-11-22): `CallAudioBridge.recover()` used a global `AtomicBoolean`, so a stale recovery sleeping/backing off for an ended call could block recovery for a newly active call; after the stale recovery woke and exited, the new call could remain unrouted, and the healthy-helper watchdog would not repair it. Recovery ownership is now tracked by `recoveringCallId`, same-call recovery is still deduped, and a stale owner can be stolen only when its call is no longer active, queuing recovery for the current call behind the single worker. No unit test added because `CallAudioBridge` is an Android `object` tightly coupled to shell/PCM/diagnostics/executors and sleep timing. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 93/93; `:app:assembleDebug` passes. No deploy performed.
- [x] **Keep PCM buffering across channel restart window** (2026-11-22): `LocalPcmChannel.start()` called `stopLocked()`, which set `running=false` and cleared pending output before the new listener was installed; agent PCM/CLEAR sent during that restart/recovery window was dropped instead of buffered. `stopLocked(keepRunning)` now keeps `running=true` for restarts while still clearing stale pending frames and resetting sockets/output, and `start()` restores stopped state if server setup fails. No unit test added because `LocalPcmChannel` is an Android `object` coupled to `android.util.Log`, sockets, and worker threads. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 93/93; `:app:assembleDebug` passes. No deploy performed.
- [x] **Ignore late transcripts after call end** (2026-11-22): `BookingAgent` cleared session state on `CallEnded` but did not gate `TranscriptReceived`, so a late transcript emitted after hangup could be processed on a reset non-terminal session and publish a post-call `ResponseGenerated`, allowing TTS to speak after the call. `BookingAgent` now tracks `callActive`, sets it on `CallStarted`/`CallRecovered`/`restoreSession()`, clears it on `CallEnded`, and ignores transcripts unless a call is active. Added a regression in `BookingAgentTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 94/94; `:app:assembleDebug` passes. No deploy performed.
- [x] **Finalize displaced call session before switching** (2026-11-22): `LocalCallSessionManager.onCallAdded()` overwrote the single current session and emitted `CallStarted`/`CallRecovered` for a different call without emitting `CallEnded` for the previous one; when the previous telecom call was later removed, `onCallRemoved()` returned early because current no longer matched, so listeners could miss hangup finalization/commit retry. `onCallAdded()` now emits `CallEnded` and publishes a null transition for a displaced previous call before installing the new session. No unit test added because the method depends on `android.telecom.Call` and the project has no Robolectric/mock framework in plain JVM tests. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 94/94; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve call-session fields on recovery startCall** (2026-11-22): `BookingRepository.startCall()` used `CallSessionDao.upsert(..., OnConflictStrategy.REPLACE)` with `CallInfo.toEntity()`, which only populates call identity fields; on process-death recovery this wiped accumulated `booking_reference`, transcript, language, state, and end fields from an existing call-session row. `startCall()` now merges into an existing row, preserving accumulated fields while refreshing phone/direction/startedAt. No unit test added because the project has no Room/Robolectric in-memory DB test harness in plain JVM tests. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 94/94; `:app:assembleDebug` passes. No deploy performed.
- [x] **Serialize backup restore on persistence worker** (2026-11-22): `AdminViewModel.restoreBackup()` and `VoiceAgentApplication.restoreBackup()` called `store.restoreBackup()` directly off the coordinator worker, allowing destructive restore to race with queued call/commit/finish writes and corrupt in-memory coordinator/reference state. `BookingPersistenceCoordinator.restoreBackup()` now runs restore on the persistence worker, refreshes booking count/active-call commit state, and both call sites route through it. Added a regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 95/95; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve TTS/agent event order after reconfigure** (2026-11-22): `VoiceAgentApplication.reconfigureTts()` detached/recreated the TTS router and attached the new router at the end of the EventBus, leaving `BookingAgent` before TTS; on the next `CallStarted`, the agent emitted the greeting before TTS reset its call generation, so the stale-token guard dropped the greeting. `reconfigureTts()` now detaches/reattaches `BookingAgent` after TTS attach, restoring the required `[...tts, agent]` ordering. Added a regression in `TtsPipelineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 96/96; `:app:assembleDebug` passes. No deploy performed.
- [x] **Re-persist active call after backup restore** (2026-11-22): `BookingPersistenceCoordinator.restoreBackup()` replaced DB tables on the worker but did not recreate the active call-session row, so transcript/state updates after restore could be dropped by no-op DAO updates and call end could fail to persist if no later `ResponseGenerated` recreated the row. Restore now re-upserts the active call and current session snapshot on the same worker before recomputing commit state. Added a regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 97/97; `:app:assembleDebug` passes. No deploy performed.
- [x] **Treat low STT confidence as low effective confidence** (2026-11-22): `SlotValidator` only warned when `extractionConfidence` was low, ignoring `BookingSession.confidence`'s min-of-extraction/STT invariant. A high-extraction/low-STT utterance could bypass the `LOW_CONFIDENCE` serious-warning guard and reach confirmation. Validation now uses `session.confidence`, preserving the existing uninitialized `> 0f` guard. Added a regression in `SlotValidatorTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 98/98; `:app:assembleDebug` passes. No deploy performed.
- [x] **Handle failed shell start replies in call audio routing** (2026-11-22): `CallAudioBridge.route()` and recovery treated any `ShellClient.start(...)` return as success, so a null/`ok:false` reply could leave an active call unrouted with no recovery while the helper process was still running. Routing now requires `reply.optBoolean("ok") == true`; on failure it stops local PCM and triggers bounded recovery, and recovery treats a bad start reply as a consumed attempt and retries within policy. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 98/98; `:app:assembleDebug` passes. No deploy performed.
- [x] **Ignore duplicate same-call LocalCallSessionManager adds** (2026-11-22): `LocalCallSessionManager.onCallAdded()` overwrote the current session and re-emitted `CallStarted`/`CallRecovered` when the same `callId` was added again, which could reset `BookingAgent` state and wipe in-progress booking data. Same-call re-adds are now idempotent no-ops; a testable internal overload preserves the `Call`-based API. Added a regression in `LocalCallSessionManagerTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 99/99; `:app:assembleDebug` passes. No deploy performed.
- [x] **Barge-in invalidates queued same-call TTS responses** (2026-11-22): `TtsOutputRouter.onCallerAudio()` cancelled and stopped the current utterance but did not bump the generation token, and `render()` unconditionally cleared `cancelled` for same-generation queued responses. A queued same-call response could therefore speak after caller barge-in. Barge-in now increments generation so queued pre-barge-in renders become stale while new post-barge-in responses remain speakable. Added a regression in `TtsPipelineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 100/100; `:app:assembleDebug` passes. No deploy performed.
- [x] **Close failed CallAudioEngine PCM connect sockets** (2026-11-22): `CallAudioEngine.connectOnce()` created a loopback PCM `Socket` but did not close it on connect/handshake failure before install, leaking a socket/FD per failed reconnect attempt in the shell helper process. The socket is now hoisted and closed in the failure path. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 100/100; `:app:assembleDebug` passes. No deploy performed.
- [x] **Latch BargeInDetector after first barge-in** (2026-11-22): `BargeInDetector.accept()` kept returning true for continued loud caller audio after the first barge-in, and `TtsOutputRouter.onCallerAudio()` bumped generation on every such frame. Because interrupted renders do not clear `speaking` when their token is stale, sustained caller audio could repeatedly invalidate post-barge-in responses. The detector now latches until rearmed and is synchronized for worker/event-bus access. Added a regression in `TtsPipelineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 101/101; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make CallAudioBridge recovery backoff interruptible** (2026-11-22): `CallAudioBridge.recover()` slept for the full backoff delay on the single `callaudio-bridge` worker, so call-end cleanup and new-call routing queued during recovery could be starved for the entire backoff period. Recovery now sleeps in 100ms chunks and breaks early when `activeCallId` changes, bounding worker starvation while preserving backoff timing. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 101/101; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve speech across Vosk internal endpoint resets** (2026-11-22): `VoskSttEngine.acceptPcm()` stored only the latest Vosk endpoint final and reset the recognizer, so `finishUtterance()` could drop speech recognized after an early Vosk endpoint or lose earlier endpoint segments before VAD `SpeechEnded`. Endpoint finals are now merged into `pendingFinal`, and `finishUtterance()` merges pending/post-reset finals via a blank-safe `mergeTranscripts()` helper. Added `VoskSttEngineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 104/104; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make call recovery snapshot writes synchronous** (2026-11-22): `CallRecoveryStore.save()/clear()` used `androidx.core.content.edit` default async `apply()`, so a process death immediately after save/clear could lose or leave a stale process-death recovery snapshot. Both writes now use `edit(commit = true)` for durable synchronous persistence. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 104/104; `:app:assembleDebug` passes. No deploy performed.
- [x] **Restore recovered session after displacement-safe call add** (2026-11-22): `VoiceAgentInCallService` restored a process-death recovered session before `LocalCallSessionManager.onCallAdded()`. When a different call was displaced, the manager emitted `CallEnded` then `CallRecovered`, causing `BookingAgent` to wipe the restored session and replace it with an empty session. The service now adds the call first, restores the saved session, and re-emits `CallRecovered` so coordinators snapshot the restored state. Added a regression in `BookingAgentTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 105/105; `:app:assembleDebug` passes. No deploy performed.
- [x] **Tombstone ended calls in CallAudioBridge** (2026-11-22): `CallAudioBridge.onCallEnded()` cleared `activeCallId` before queued cleanup ran, allowing a late `route()` for the same ended call to reclaim it and re-route audio after cleanup. Ended call IDs are now tombstoned and rejected by `route()`, preventing stale same-call resurrection. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 105/105; `:app:assembleDebug` passes. No deploy performed.
- [x] **Recommit active confirmed booking lost by backup restore** (2026-11-22): `BookingPersistenceCoordinator.restoreBackup()` recomputed terminal commit state only from the restored DB; if an older backup omitted an already-committed active confirmed session, it cleared the in-memory guard and allowed duplicate recommit/inventory reservation on the next response or call-end retry. Restore now recommits the still-active completed+confirmed session when the restored DB lacks its booking, applying the same Stored/Rejected/Failed handling as normal persistence. Added a regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 106/106; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard recovery snapshot against mismatched session** (2026-11-22): `CallRecoveryCoordinator.persist()` could save a stale/default session on the first `CallRecovered` emitted before `BookingAgent.restoreSession()` reinstalled the recovered session after process death. That created a process-death window where the on-disk snapshot had the recovered call ID but a mismatched/null-call session, losing in-progress booking state on next recovery. `persist()` now skips saving when the provided session belongs to a different call. Added a regression in `CallRecoveryCoordinatorTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 107/107; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make admin inventory capacity update atomic** (2026-11-22): `BookingRepository.updateRoomInventory()` read inventory, then wrote back `capacity` and stale `reserved`, so a concurrent booking commit that atomically incremented `reserved` in `BookingDao.reserve()` could be clobbered by the admin update, corrupting inventory accounting and weakening overbooking protection. Replaced the read-modify-write with an atomic `RoomInventoryDao.updateCapacity()` SQL update that clamps capacity below `reserved` without touching `reserved`, and added repository-level regressions in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 109/109; `:app:assembleDebug` passes. No deploy performed.
- [x] **Do not recommit admin-cancelled recovered call** (2026-11-22): `BookingDao.hasConfirmedBooking()`/`confirmedReference()` only looked for `CONFIRMED` rows, so a process death after a confirmed commit plus admin cancellation could leave `BookingPersistenceCoordinator` with no terminal commit marker on recovery and recommit/re-reserve inventory on `ResponseGenerated`/`CallEnded`. DAO idempotency queries now treat any booking row for the `callId` as already committed and return the latest reference, preserving admin cancellation while preventing duplicate recommit. Added regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 110/110; `:app:assembleDebug` passes. No deploy performed.
- [x] **Restore booking reference on finish after restart** (2026-11-22): `BookingRepository.finishCall()` only wrote `referencesByCall[callId]` into the call session row, so after process restart the in-memory map was empty and a recovered/ended call could lose its durable booking-reference correlation even when the booking row existed. `finishCall()` now falls back to `bookings.confirmedReference(callId)` before persisting the finish. Added regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 111/111; `:app:assembleDebug` passes. No deploy performed.
- [x] **Prevent backup restore from clobbering newer call state** (2026-11-22): `BookingPersistenceCoordinator.restoreBackup()` ran on the persistence worker but wrote call-scoped volatile state (`terminalCommitCallId`, `committedReference`, `status`, `lastError`) unconditionally after restore/recommit, so a `CallStarted`/`CallRecovered` for a newer call on the event thread could have its in-memory commit guard/UI state overwritten by stale restore results. Restore now refreshes `storedBookingCount` unconditionally but only applies call-scoped state when `activeCallId` still matches the call captured for restore. Added regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 112/112; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve duplicate child ages in extraction** (2026-11-22): `BookingEntityExtractor` applied `.distinct()` to parsed child ages, collapsing legitimate duplicates (e.g., two children both aged 5) into a single value; because `SlotValidator` only rejects when `childAges.size > session.children`, the undercount silently passed, losing child-age data in confirmation/readback/persistence. Removed value-based deduplication and kept match-order ages. Added regression in `BookingTextParserTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 114/114; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make TTS reconfiguration listener reorder atomic** (2026-11-22): `VoiceAgentApplication.reconfigureTts()` detached and reattached `BookingAgent` to restore TTS-before-BookingAgent ordering, creating a window where concurrent `VoiceAgentEventBus.emit()` could miss `TranscriptReceived`/`CallEnded` for an active call. Added `VoiceAgentEventBus.moveToEnd()` with synchronized snapshot/reorder semantics and switched reconfigure to use it, eliminating the unsubscribe window. Added EventBus regression tests. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 116/116; `:app:assembleDebug` passes. No deploy performed.
- [x] **Prevent stale recovered-call worker from clobbering new call state** (2026-11-22): `BookingPersistenceCoordinator` handled `CallRecovered` by enqueuing worker DB reads and then unconditionally writing `terminalCommitCallId`, `committedReference`, and status, so a delayed recovery task could overwrite newer `CallStarted` call-scoped state. Recovery worker now reads commit state, verifies `activeCallId` still matches before applying call-scoped state/startCall, and skips stale updates. Added regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 117/117; `:app:assembleDebug` passes. No deploy performed.
- [x] **Route conflicting guest-count warnings to guest/room state** (2026-11-22): `BookingStateMachine.stateForIssue()` mapped all `CONTRADICTORY_INFORMATION` to `DATES`, so conflicting adult/children count warnings (stored in `session.lastError`, surfaced as serious validation warnings) misrouted recovery to date collection instead of guests/rooms. `askIssue()` now passes the pre-overwrite `lastError` and `stateForIssue()` routes contradictory adult/child/room conflicts to `GUESTS_AND_ROOMS`, falling back to `DATES` for other contradictions. Added regression in `BookingStateMachineTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 118/118; `:app:assembleDebug` passes. No deploy performed.
- [x] **Clear stale persistence error after successful retry commit** (2026-11-22): `BookingPersistenceCoordinator.persistResponse()` cleared `lastError` on `CommitResult.Rejected`/`Failed` paths in `restoreBackup` but not on the `Stored` success path in `persistResponse`, so a transient commit failure followed by a successful retry left a stale `lastError` in admin status/UI despite the booking being durably stored. Cleared `lastError` on successful `Stored` commit. Strengthened regression in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 118/118; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make admin room-type mutations atomic against reservations** (2026-11-22): `BookingRepository.removeRoomType()` did `find` then unconditional `DELETE`, allowing a concurrent booking `reserve()` to increment `reserved` between checks and delete the row with active reservations; `addRoomType()` used REPLACE upsert that could overwrite reserved/capacity. `RoomInventoryDao` now uses atomic `insert(..., OnConflictStrategy.IGNORE)` and `deleteIfEmpty(... WHERE reserved = 0)`, and repository methods use them. Added regressions in `PersistenceTest.kt`. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 120/120; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard TTS render claim against generation-race state clobber** (2026-11-22): `TtsOutputRouter.render()` checked generation before claiming state, then unconditionally set `cancelled=false`, `speaking=true`, and armed barge-in; a concurrent generation bump (stop/reset/barge) between check and claim could leave stale speaking/cancellation state, allowing spurious barge-in on the event thread to bump generation again and drop legitimate queued responses. Render now claims with a generation token (`speakingToken`), rechecks generation, cleans up only its own claim in `finally`, and `onCallerAudio()` ignores stale speaking state and uses CAS for barge-in increments. No deterministic timing-seam regression test added; existing TTS/pipeline tests pass. `:app:lintDebug` 0 errors / 16 warnings; `:app:testDebugUnitTest` 120/120; `:app:assembleDebug` passes. No deploy performed.
- [x] **Read Vosk partial transcripts from partial key** (2026-11-23): `VoskSttEngine.textOf()` only read `{"text":"..."}`, so Vosk `partialResult` payloads (`{"partial":"..."}`) were always parsed as null. `RecognitionPipeline` never updated `lastPartial`, making the SpeechEnded fallback `finishUtterance() ?: lastPartial` ineffective and losing partial-transcript debug/UI state. Parser now accepts both keys (prefers `text`, falls back to `partial`) via internal `transcriptTextOf()`; added unit tests in `VoskSttEngineTest.kt` and `testImplementation("org.json:json:20231013")` for JVM JSON parsing. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 123/123; `:app:assembleDebug` passes. No deploy performed.
- [x] **Stop CallAudioEngine on fatal capture read failure** (2026-11-23): `CallAudioEngine.captureLoop()` returned on fatal `AudioRecord.read()` error while leaving `running`/session active, creating a zombie capture session that stayed deaf to caller audio but still reported an active call. `Session.close()` is now idempotent and self-join-safe, and fatal capture failures asynchronously stop the session for the affected call. No pure JVM unit test added (Android AudioRecord/AudioTrack dependency); existing unit/lint/assemble verification passes. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 123/123; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard delayed DTMF callbacks against disconnected-call crashes** (2026-11-23): `CallCommandController.playDtmfSequence()` posted delayed `stopDtmfTone()`/next `playDtmfTone()` callbacks to the main looper without exception protection; if the telecom `Call` disconnected/became invalid before a delayed callback ran, exceptions could escape the posted `Runnable` and crash the app. Delayed DTMF sequence steps now catch exceptions and abort the sequence safely. No pure JVM unit test added (Android `Call`/Handler/Telecom dependencies); existing unit/lint/assemble verification passes. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 123/123; `:app:assembleDebug` passes. No deploy performed.
- [x] **Validate restored inventory invariants in backup codec** (2026-11-23): `BookingBackupCodec.decodeInventory()` accepted any `capacity`/`reserved` ints, so a corrupted/hand-edited plaintext VBACKUP1 (or any decoded backup payload) could restore invalid inventory like `capacity=1,reserved=-10`; `BookingDao.reserve()`'s `capacity - reserved >= rooms` check could then over-reserve and corrupt accounting. Decode now rejects blank room types, negative capacity, and reserved outside `0..capacity`. Added regression in `Phase7HardeningTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 124/124; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard stale CallRecoveryCoordinator saves against ended/switched calls** (2026-11-23): `CallRecoveryCoordinator.persist()` enqueued recovery snapshot saves without a worker-time active-call recheck and read `committedProvider()` at worker execution time, so a stale save could resurrect a snapshot for an ended/switched call or pair a call snapshot with a late committed reference. Persist now captures `committedReference` on the event thread and skips worker saves when `callProvider()?.callId` no longer matches the captured call. Added regressions in `CallRecoveryCoordinatorTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 126/126; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reject stale LocalPcmChannel installs after call/session rotation** (2026-11-23): `LocalPcmChannel.serve()` installed an authenticated shell PCM connection unconditionally after handshake, so a stale serve thread accepted before `start()` rotation could overwrite a newer call's active client/output, drain pending frames to the wrong socket, and later trigger stale disconnect recovery. Serve now carries a connection generation and, under `writeLock`, installs only when running/callId/token/generation still match; stale connections are rejected without becoming active. No pure JVM unit test added (`android.util.Log` dependency, no Robolectric/log stub). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 126/126; `:app:assembleDebug` passes. No deploy performed.
- [x] **Skip duplicate CallAudioBridge routes for already-active calls** (2026-11-23): `CallAudioBridge.route()` skipped same-call re-routes only when the call was not recovering, so an `onCallRecovered`/`onCallActive` arriving during recovery queued a route task that ran after recovery restored audio and restarted `LocalPcmChannel`, causing avoidable disconnect/recovery churn. Route now returns immediately when `activeCallId` already matches the call; recovery remains responsible for reconnect/failure handling. No pure JVM unit test added (Android object with shell/diagnostics/executor dependencies). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 126/126; `:app:assembleDebug` passes. No deploy performed.
- [x] **Recover CallAudioBridge after transient helper launch failures** (2026-11-23): `CallAudioBridge.route()` claimed `activeCallId` then returned when `ShellLauncher.ensureRunning()` was not `Running`, without starting `LocalPcmChannel` or triggering bounded recovery. A transient `Result.Failed` launch could leave an active call without routed audio. Route now triggers `recover()` for `Result.Failed` when the call is still active and not already recovering; `PairingRequired`/`NeedsWifi` remain non-retrying setup states. No pure JVM unit test added (Android object with shell/diagnostics/executor dependencies). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 126/126; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make ShellClient token initialization atomic and persistent** (2026-11-23): `ShellClient.token` lazily generated a new token on each read when prefs were unset and wrote it with async `apply()`, so concurrent first accesses across `ShellClient` instances could return/persist divergent tokens and leave the running shell server and app control/PCM auth out of sync. Token initialization now uses a class-level lock, double-checks prefs, and persists with `commit=true`. No pure JVM unit test added (Android SharedPreferences/context; no Robolectric). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 126/126; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard stale BookingPersistenceCoordinator persistResponse state writes** (2026-11-23): `persistResponse()` and the `CallEnded` retry/final-status worker block could mutate call-scoped coordinator state (`terminalCommitCallId`, `committedReference`, `lastError`, `status`) after a call ended or a new call started, clobbering active-call UI/admin state. DB work remains intact, but in-memory mutations are now gated by `activeCallId == null || activeCallId == callId` checked at mutation time; global booking count refresh still applies. Added regression in `PersistenceTest`; updated an existing stale-commit fake store to implement `hasCommittedCall`/`committedReference` for realistic DB dedup. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 127/127; `:app:assembleDebug` passes. No deploy performed.
- [x] **Prevent RecognitionPipeline stale partial transcript leak across calls** (2026-11-23): `RecognitionPipeline.start()` fast/slow success paths did not clear `lastPartial`, and `onAudio()` could overwrite `lastPartial` or emit a transcript after `stop()` cleared call state, allowing a late/stale partial from call A to be emitted on call B's `SpeechEnded`. `start()` now clears `lastPartial` on both ready paths, and `onAudio()` rechecks `active` after `acceptPcm`, before storing `lastPartial`, in the VAD event loop, and before emitting `TranscriptReceived`. No pure JVM unit test added (Android-coupled singleton). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 127/127; `:app:assembleDebug` passes. No deploy performed.
- [x] **Avoid RecognitionPipeline cross-engine mixing during reconfigure** (2026-11-23): `onAudio()` read the volatile `engine` field multiple times, so an admin STT reconfigure swapping engines mid-utterance could `acceptPcm` on engine A and `finishUtterance` on engine B, dropping/corrupting the utterance. `onAudio()` now captures `currentEngine` once per invocation and uses it consistently for readiness, `acceptPcm`, and `finishUtterance`. No pure JVM unit test added (Android-coupled singleton). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 127/127; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard restoreBackup stale in-memory state writes** (2026-11-23): `BookingPersistenceCoordinator.restoreBackup()` checked `activeCallId` before applying restore results but could still mutate call-scoped in-memory state (`terminalCommitCallId`, `committedReference`, `lastError`, `status`) after a concurrent `CallStarted`/`CallEnded` changed `activeCallId` during the post-restore window. DB restore/recommit/count refresh remain intact, but call-scoped in-memory mutations now recheck `activeCallId == null || activeCallId == callId` at mutation time. No deterministic pure JVM regression added (race window is not hookable without test seams); fix follows the established `persistResponse` guard pattern. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 127/127; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make AndroidTtsEngine synthesis cleanup exception-safe** (2026-11-23): `AndroidTtsEngine.synthesize()` created a temp WAV file and registered a pending utterance, but if `synthesizeToFile()` threw or `await()` was interrupted, it could leak the temp file and stale pending entry because cleanup only ran on normal/error returns. Synthesis is now wrapped so unexpected exceptions/interrupts fail the waiter and return a failure, and `pending.remove(...)` + `file.delete()` run in `finally`. No pure JVM unit test added (Android `TextToSpeech`/context dependency; no Robolectric seam). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 127/127; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard stale persistence worker failure status clobber** (2026-11-23): `BookingPersistenceCoordinator.enqueue()` unconditionally wrote `lastError`/`status = "persistence error"` when any worker task threw, so a stale call-scoped task (e.g., `finishCall` for an ended call) could clobber a newer active call's status/error. `enqueue` now accepts an optional `callId` and only writes failure status when `callId` is null or matches the current/no active call; call-scoped enqueue sites pass their call ID, and CallStarted/CallRecovered success status writes are also guarded. Added regression in `PersistenceTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 128/128; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve RecognitionPipeline last partial on null partial frames** (2026-11-23): `RecognitionPipeline.onAudio()` unconditionally overwrote `lastPartial` with `acceptPcm()`'s result, so a null/empty partial frame could erase the last good partial and cause `SpeechEnded` fallback to drop a recognized utterance when `finishUtterance()` returned blank. `lastPartial` is now updated only when a non-null partial is present; existing SpeechStarted/emit/start/stop/reset clears still prevent cross-utterance leakage. No pure JVM unit test added (Android-coupled singleton). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 128/128; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reroute CallAudioBridge after bounded recovery exhaustion** (2026-11-23): `CallAudioBridge` could leave an active call permanently unrouted when helper recovery exhausted its bounded retries: watchdog reset `restartFailures` on a healthy helper but did not reroute, and `route()` ignored same-call reroutes. Watchdog now force-reroutes the active call (resetAgent=false) when the helper returns healthy after failures and no recovery owns the call; `route()` accepts a `force` flag for this case. No pure JVM unit test added (Android-coupled singleton). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 128/128; `:app:assembleDebug` passes. No deploy performed.
- [x] **Clear stale committed reference on recovered call switch** (2026-11-23): `BookingPersistenceCoordinator` did not clear `committedReference`/`terminalCommitCallId` when handling `CallRecovered` for a different call, allowing a previous call's committed reference to leak into UI/admin state and into `CallRecoveryCoordinator` snapshots captured at event time (recovery coordinator is subscribed before persistence). `CallRecovered` now clears stale commit state when `terminalCommitCallId` differs, `committedReferenceForCall(callId)` was added, and `VoiceAgentApplication` wires recovery's `committedProvider` to the call-aware helper. Added regression in `PersistenceTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 129/129; `:app:assembleDebug` passes. No deploy performed.
- [x] **Drain CallAudioEngine capture during PCM reconnect** (2026-11-23): `CallAudioEngine.captureLoop()` slept and skipped `readFrame()` when the app PCM output was disconnected, so AudioRecord buffers could overrun during reconnects longer than the small capture buffer window, dropping/corrupting caller audio after reconnect. Capture now always drains `readFrame()` and only skips sending when output is null. No pure JVM unit test added (Android AudioRecord/AudioTrack dependency). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 129/129; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard stale CallEnded against same-call reactivation** (2026-11-23): A stale `CallEnded` worker task could finish/retry-commit a same `callId` after it was reactivated by `CallRecovered`, leaving the active call marked ended in DB and status incorrectly closed. The `CallEnded` worker now returns early when `activeCallId == callId`; `BookingRepository.startCall()` also clears `endedAt/finalState` when re-registering an existing call as defense-in-depth for reactivation races. Added regression in `PersistenceTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 130/130; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard CallAudioBridge route claim against ended-call TOCTOU** (2026-11-23): `CallAudioBridge.route()` could pass the `endedCallIds` check, lose a race to `onCallEnded()`, then reclaim `activeCallId` and enqueue a stale route that restarted PCM/shell for an ended call. `route()` now rechecks `endedCallIds` after claiming and clears the stale claim if needed, and the worker route block also guards on `endedCallIds`. No pure JVM unit test added (Android-coupled singleton with hardcoded executors/channels). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 130/130; `:app:assembleDebug` passes. No deploy performed.
- [x] **Avoid blocking CallAudioBridge worker during recovery backoff** (2026-11-23): `CallAudioBridge.recover()` ran the bounded helper-restart loop and `Thread.sleep` backoff on the single `callaudio-bridge` worker, blocking queued `route()`/`onCallEnded()` cleanup for other/new calls during recovery delays. Recovery is now split into async attempt/resume steps: attempts run on the worker, backoff is scheduled on the watchdog, and stale scheduled tasks clear `recoveringCallId` only when the call is no longer active/owned. No pure JVM unit test added (Android-coupled singleton with hardcoded executors/channels/sockets). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 130/130; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard LocalPcmChannel dispatch against stale superseded connections** (2026-11-23): `LocalPcmChannel.serve()` could dispatch a caller PCM frame read from an old/superseded socket after `start()`/re-route replaced the active connection, emitting stale `AudioReceived` and contaminating the current call's STT. Dispatch now checks active connection identity under `writeLock` (`client === connection`) before calling `onCallerPcm` and breaks when superseded. No pure JVM unit test added (Android singleton uses `android.util.Log`/socket threads; not isolated in current plain JVM test setup). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 130/130; `:app:assembleDebug` passes. No deploy performed.
- [x] **Prevent stale forced CallAudioBridge reroute from hijacking active call** (2026-11-23): A watchdog force-reroute could read `activeCallId=A`, lose a race to call `B` becoming active, then `route(A, force=true)` overwrote `activeCallId` back to `A` and enqueued stale routing, stealing audio from active `B`. `route()` now reads `activeCallId` once and returns when `force && current != callId`, while preserving normal same-call force reroutes. No pure JVM unit test added (Android-coupled singleton with hardcoded executors/channels/sockets). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 130/130; `:app:assembleDebug` passes. No deploy performed.
- [x] **Avoid stale CallAudioEngine PCM failure killing healthy reconnect** (2026-11-23): `CallAudioEngine.captureLoop()`/`pumpLoop()` could write/read a stale closed socket after a successful reconnect installed a new output/socket; the resulting failure called `retry()`, which could close the healthy replacement connection and cause avoidable audio churn. Capture now writes the current output under `writeLock` and only retries when the failed stream is still current or no output exists with no reconnect in progress; pump applies the same current-socket guard before retrying. No pure JVM unit test added (Android AudioRecord/AudioTrack/socket/thread coupled). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 130/130; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard stale BookingPersistenceCoordinator persistResponse on same-call reactivation** (2026-11-23): A queued `ResponseGenerated`/CallEnded retry `persistResponse` task for call `C` could run after `C` was ended and reactivated with the same `callId`; because `activeCallId==C` again, the stale task could overwrite DB call state and even commit a stale completed+confirmed session. `BookingPersistenceCoordinator` now tracks an activation generation (bumped on new CallStarted/CallRecovered activations), passes generation through call-scoped enqueue/persistResponse, and skips stale same-call-reactivation tasks before DB update/commit/in-memory mutation. Added regression in `PersistenceTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 131/131; `:app:assembleDebug` passes. No deploy performed.
- [x] **Prevent CallAudioEngine reconnect from installing socket after teardown** (2026-11-23): `CallAudioEngine.connectOnce()` could complete a reconnect after `Session.close()` set `running=false` and released resources, installing a new socket/output under `writeLock` with no post-teardown guard and leaking the shell-side connection because reconnect threads are unjoined. `connectOnce()` now checks `running/closed` under `writeLock` before installing and closes the connection if teardown won the race. No pure JVM unit test added (Android AudioRecord/AudioTrack/socket/thread coupled). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 131/131; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reset CallAudioBridge recovery budget on call takeover** (2026-11-23): `CallAudioBridge.route()` could take over a different active call while `restartFailures` remained exhausted from a previous call, causing `recover()` for the new call to hit the bounded-restart limit immediately and leave it unrouted after a transient helper failure. On different-call takeover, `route()` now resets `restartFailures` and clears a stale `recoveringCallId` gate owned by the previous call. No pure JVM unit test added (Android-coupled singleton with hardcoded executors/channels/sockets). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 131/131; `:app:assembleDebug` passes. No deploy performed.
- [x] **Allow last-chance confirmed commit when another call becomes active** (2026-11-23): `BookingPersistenceCoordinator.persistResponse()` returned early for any non-current call, so a CallEnded last-chance retry of a completed+confirmed booking could be dropped if another call became active before the worker ran. The early guard now allows non-current calls only for pending completed+confirmed commits (`terminalCommitCallId != callId`); DB update/commit may proceed, while in-memory coordinator state updates remain `isCurrentCall()`-guarded. Added regression in `PersistenceTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 132/132; `:app:assembleDebug` passes. No deploy performed.
- [x] **Escalate repeated low-confidence slot updates to human takeover** (2026-11-23): `BookingStateMachine.continueFlow()` treated `LOW_CONFIDENCE`/`CONTRADICTORY_INFORMATION` serious warnings via `askIssue()`, which reset `attempts` to 0; combined with `BookingSessionUpdater` resetting attempts on slot-bearing updates, parseable low-STT-confidence turns could loop indefinitely and bypass max-attempt takeover. `continueFlow()` now takes `previousAttempts`, increments attempts for serious warnings, escalates to `HUMAN_TAKEOVER` at `maxAttempts`, and preserves issue state/response otherwise. Added regression in `BookingStateMachineTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 133/133; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make backup snapshots transactionally consistent** (2026-11-23): `BookingRepository.snapshot()` performed four independent Room reads, so an admin backup/export could interleave with a concurrent booking commit and capture a booking-less inventory reservation (or mixed call/history state). Restoring such a backup could later recommit an active completed call and reserve the same room twice. Added `BookingDao.snapshot(calls, inventory)` with `@Transaction`; `BookingRepository.snapshot()` now delegates to it. Added regression in `PersistenceTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 134/134; `:app:assembleDebug` passes. No deploy performed.
- [x] **Buffer pre-active greeting PCM per call** (2026-11-23): `LocalCallSessionManager` emitted `CallStarted` while calls were still ringing/dialing, so `BookingAgent`/TTS generated the greeting before `CallAudioBridge` started `LocalPcmChannel`; pre-start frames were dropped and never replayed when the call became active. Back-to-back calls could also leak stale queued PCM. `PendingPcmBuffer` is now call-scoped with retain/drain/clear semantics; `LocalPcmChannel` buffers same-call frames before start, drains only same-call frames on handshake, rejects stale/discarded-call writes, and `stop(callId)` no longer wipes a newer call’s queued greeting. `CallAudioBridge`, app TTS wiring, and `Phase0LocalAgent` now pass call IDs. Added regressions in `PendingPcmBufferTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 137/137; `:app:assembleDebug` passes. No deploy performed.
- [x] **Always stop ended calls in the shell helper** (2026-11-23): `CallAudioBridge.route()` claims `activeCallId` before the blocking helper launch, so a failed/newer call route could leave the displaced call still routed in `CallAudioEngine`; `onCallEnded()` then returned early because it was no longer the active call, leaving its capture/playback alive and feeding residual audio into the current call. `onCallEnded()` now always sends the call-keyed `ShellClient.stop(callId)` while local channel teardown and `restartFailures` reset remain limited to the active call. Added pure planner regressions in `CallAudioBridgeTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 139/139; `:app:assembleDebug` passes. No deploy performed.
- [x] **Release native audio resources on failed session startup** (2026-11-23): `CallAudioEngine.Session` created `AudioRecord`/`AudioTrack` in property initializers, so a `buildTrack()`/`startRecording()`/`play()` failure aborted construction before the session was published and leaked the already-created capture client; repeated helper retries could exhaust audio resources. Resource creation moved into `start()` with created flags, `CallAudioEngine.start()` now closes a failed session before rethrowing, and `close()` releases only resources that were actually created. No pure JVM unit test added (Android `AudioRecord`/`AudioTrack`/socket/thread coupled). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 139/139; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reroute calls left unrouted by helper setup failures** (2026-11-23): when `route()` claimed a call but the helper launch returned `PairingRequired`/`NeedsWifi`, it returned without routing while `restartFailures` stayed 0; if pairing completed before the first watchdog tick, `checkHelperHealth()` saw a healthy helper but no failure counter and skipped its forced reroute, and the duplicate-route guard blocked later same-call attempts. Added an `awaitingRoute` flag set on claim and cleared once the helper is running or recovery takes over; the watchdog now reroutes when either `awaitingRoute` or `restartFailures` indicates an unrouted call, with recovery owner still suppressing duplicates. Added pure planner regressions in `CallAudioBridgeTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 142/142; `:app:assembleDebug` passes. No deploy performed.
- [x] **Resume STT when a missing model is installed mid-call** (2026-11-23): `RecognitionPipeline.start()` bails with `active=false` when the selected Vosk model is missing, and `AdminViewModel.installModel()` only installed files, so a call that began before installation stayed deaf until hangup or an unrelated STT reconfigure. Added `RecognitionPipeline.onModelInstalled(language)`, which restarts recognition only for an in-progress call using that language, and call it from the admin install success path. No pure JVM unit test added (`AdminViewModel`/`RecognitionPipeline` are Android-coupled without an injected model-installed callback). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 142/142; `:app:assembleDebug` passes. No deploy performed.
- [x] **Resume STT after main-console model install** (2026-11-23): the main console's "Install STT model" button had the same gap as the admin panel: it downloaded files without notifying `RecognitionPipeline`, so a live call that began with a missing model remained deaf after installation. `MainActivity.installModel()` now calls `RecognitionPipeline.onModelInstalled(language)` on success (idempotent for no-call/already-active/other-language). No pure JVM unit test added (Android `Activity`/singleton coupled). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 142/142; `:app:assembleDebug` passes. No deploy performed.
- [x] **Extract coordinated child-age lists** (2026-11-23): `BookingEntityExtractor.CHILD_AGE` captured only the first number after one age marker, so "two children aged 5 and 7" / "dwoje dzieci w wieku 5 i 7 lat" produced a single age; `SlotValidator` only rejects more ages than children, so the undercount reached confirmation readback and the persisted booking. The regex now captures a short comma/and/i-separated list and each number is extracted separately, while repeated markers still work. Added regressions in `BookingTextParserTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 143/143; `:app:assembleDebug` passes. No deploy performed.
- [x] **Buffer PCM for a new call while the old output is installed** (2026-11-23): `LocalCallSessionManager` makes a newly arrived call current and emits `CallStarted` before `CallAudioBridge.route()` reaches `LocalPcmChannel.start()`, so the new call's synchronous greeting could hit `write()` while the displaced call's output stream was still installed; the old guard then dropped every frame and the greeting was lost. Added `planPcmWrite()` with DROP/BUFFER/DIRECT outcomes: stale/discarded calls are dropped, output-less writes are buffered, matching installed output writes directly, and a new current call is buffered until its own connection is installed. Added five pure planner regressions in `CallAudioBridgeTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 148/148; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reconfigure speech when the main-console language toggle is used** (2026-11-23): `MainActivity`'s language button only updated `AppPreferences.language`, while `RecognitionPipeline` caches the language of the loaded recognizer and `AdminViewModel.setLanguage()` already calls `app.reconfigureStt()` plus `app.warmUpTts()`. Switching language during a live call from the main console therefore kept emitting `TranscriptReceived(..., "pl")` with the old recognizer for the rest of the call. The button now mirrors the admin path: reconfigure STT (which resumes an active call), warm up TTS prompts for the new language, then update the label. No pure JVM unit test added (`Activity`/`Application`/singleton coupled). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 148/148; `:app:assembleDebug` passes. No deploy performed.
- [x] **Point in-call UI controls at the current session call** (2026-11-23): `InCallActivity` used `CallRegistry.snapshot().firstOrNull()`, i.e. the oldest registered call, while `LocalCallSessionManager` switches its single session to the newest call on call waiting. If B arrived while A was active, the UI displayed A and End/Hold/Answer/DTMF commands targeted A's `callId`. Added pure `CallRegistry.selectCurrentCall()` to resolve the registry entry by `LocalCallSessionManager.current.callId` and used it for rendering, the timer, and command dispatch; `VoiceAgentInCallService` now calls `CallRegistry.notifyChanged()` after the session switch so an already-open UI re-renders for B. Added three pure selection regressions in `CurrentCallSelectionTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 151/151; `:app:assembleDebug` passes. No deploy performed.
- [x] **Drop caller PCM from displaced or ended calls** (2026-11-23): `CallAudioBridge.onCallerPcm()` ignored its `callId` and emitted every frame as an untagged `AudioReceived` event. With call waiting, `LocalCallSessionManager` switches to B before `route(B)` replaces the installed PCM connection, so A's still-active connection could feed A's speech into B's STT/barge-in and corrupt or confirm B's booking. Added pure `planCallerPcmDelivery()` and gated delivery on the current session ID plus the ended-call tombstone; added four regressions in `CallAudioBridgeTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 155/155; `:app:assembleDebug` passes. No deploy performed.
- [x] **Block silent confirmation of far-future bookings** (2026-11-23): `SlotValidator` emitted `TOO_FAR_IN_FUTURE` as a warning, but `BookingStateMachine` only routes errors to `askIssue()` and only escalates low-confidence/contradiction warnings, so the localized "confirm with reception" prompt and its `DATES` mapping were dead code and a >365-day booking could be completed with a plain "Yes". The condition is now a validation error, so both collection and confirmation paths surface the prompt and keep the session unconfirmed. Added regression in `BookingStateMachineTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 156/156; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make TTS reconfiguration a single bus swap** (2026-11-23): `VoiceAgentApplication.reconfigureTts()` detached the old TTS router, shut it down, attached a new one, then moved `BookingAgent` to the end in separate EventBus critical sections. An event emitted between detach/attach missed TTS entirely (lost greeting or unstopped playback), and an event between attach and reorder saw BookingAgent before TTS, so the greeting's nested `ResponseGenerated` used a stale generation and was dropped. Added `VoiceAgentEventBus.replaceAndOrder()` to remove the old router, add the new one, and move BookingAgent last in one synchronized step; `reconfigureTts()` now swaps before shutting down the old router. Added regression in `VoiceAgentEventBusTest` covering nested replies and single TTS subscriber. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 157/157; `:app:assembleDebug` passes. No deploy performed.
- [x] **Clear recovery snapshots synchronously on call end** (2026-11-23): `CallRecoveryCoordinator` queued `store.clear()` on its worker, but a quick redial could reach `VoiceAgentInCallService.onCallAdded()` and read the old snapshot before that task ran. `RecoveryCallMatcher` then reused the ended call's ID for the new call, restoring its session and making `CallAudioBridge` reject the route via the ended-call tombstone, so the caller got no greeting and no audio path. `CallEnded` now clears the snapshot before dispatch returns; stale in-flight saves still skip via the existing current-call guard. Added a blocked-worker regression in `CallRecoveryCoordinatorTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 158/158; `:app:assembleDebug` passes. No deploy performed.
- [x] **Hold the full first prompt in the pending PCM buffer** (2026-11-23): `PendingPcmBuffer` defaulted to 250 frames (~5 s), but the combined greeting + date question is ~10-12 s of paced 20 ms frames and is generated at `CallStarted`, before the helper/PCM handshake can complete (especially after reboot). Frames after the 250th were dropped, so the caller could hear a cut-off prompt and never hear the date question. Raised the bounded default to 1,000 frames (~20 s, ~640 KB payload) while keeping the explicit saturation test. Added full-prompt regression in `PendingPcmBufferTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 159/159; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve buffered PCM across same-call helper recovery** (2026-11-23): all three recovery teardown paths in `CallAudioBridge` (failed route start, `attemptRecovery()` before restarting the helper, and a second failed start in `resumeRecovery()`) called `LocalPcmChannel.stop(callId)`, which tombstoned the still-active call and cleared its queued PCM. The greeting generated at `CallStarted` was wiped, and frames rendered while the helper restarted were dropped, so a recovered caller heard nothing. Added `LocalPcmChannel.detachForRecovery(callId)` which tears down the dead socket/output but keeps the call untombstoned and its pending frames; the next successful handshake flushes them in order. Normal ended/displaced-call `stop(callId)` semantics are unchanged. Added regressions in `PendingPcmBufferTest` (retain-then-flush) and `CallAudioBridgeTest` (buffer vs drop planner states). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 162/162; `:app:assembleDebug` passes. No deploy performed.
- [x] **Ignore audio sync from displaced Telecom calls** (2026-11-23): `VoiceAgentInCallService.syncCallAudio()` ran for every registered call's state callback. `LocalCallSessionManager.onStateChanged()` already ignored non-current calls, but a late callback from a call displaced by call waiting still reached `CallAudioBridge.route()`, which retargeted the shell helper to the old call and discarded the current call's buffered greeting. Added pure `shouldSyncAudioForCall(currentCallId, callId)` and guard at the top of `syncCallAudio()` so only the session owner can drive routing; initial `onCallAdded()` sync still runs because the manager installs the new call as current first. Three regressions in `LocalCallSessionManagerTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 165/165; `:app:assembleDebug` passes. No deploy performed.
- [x] **Split composite prompts for recorded TTS** (2026-11-23): `BookingStateMachine.begin()` emitted the greeting and date question as one combined string, and the same pattern appeared in the unrecognized-utterance repeat and GUEST_DETAILS prompt. `TtsPhraseCatalog.forText()` matches whole strings, so the default recorded-TTS provider found no recording for the composite; on an offline device with no Android voice the chain ended in silence, and even with a voice installed the first prompt was synthesized instead of using the installed WAVs. `AgentReply` now carries `prompts` (defaulting to the single combined response), the three composite reply sites list their catalogued phrases, and `BookingAgent.publish()` emits one `ResponseGenerated` per prompt. Combined `response` text is unchanged for persistence/recovery. Regressions in `TtsPipelineTest` (catalog entries), `BookingAgentTest` (two first-turn events), and `BookingStateMachineTest` (begin + GUEST_DETAILS). `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 168/168; `:app:assembleDebug` passes. No deploy performed.
- [x] **Keep the restart budget bounded during helper recovery** (2026-11-23): `CallAudioBridge.checkHelperHealth()` reset `restartFailures = 0` on every healthy-helper watchdog tick, even when `planHealthyHelperReroute()` returned null because recovery still owned the helper. A slow `ShellLauncher.ensureRunning()` (up to ~10 s on a bad link) could let a 15 s tick reset the counter mid-sequence, defeating `MAX_HELPER_RESTARTS` and restarting the helper indefinitely while shell-side `start()` kept failing. Added pure `planHealthyHelperTick()` returning the reroute target plus `resetRestartFailures = reroute != null`; the watchdog now clears the budget only when it actually reroutes. Three regressions in `CallAudioBridgeTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 171/171; `:app:assembleDebug` passes. No deploy performed.
- [x] **Treat fatal AudioTrack writes as a call failure** (2026-11-23): `CallAudioEngine.Session.playbackLoop()` ignored the return value of `AudioTrack.write()`. A negative error code (dead object, bad value, invalid operation) or a throw from a concurrently released track made the loop silently discard queued agent PCM or die, while the call still appeared routed and the caller heard nothing — unlike the already-fatal `AudioRecord.read()` path. Added pure `playbackWriteFailed(bytesWritten)` and made the loop log and asynchronously stop only the affected call on a negative result or exception (the `running` guard avoids a spurious stop during teardown). Two regressions in a new `CallAudioEngineTest`. `:app:lintDebug` 0 errors / 17 warnings; `:app:testDebugUnitTest` 173/173; `:app:assembleDebug` passes. No deploy performed.
- [x] **Keep each date range side's resolved month** (2026-11-23): `DateParser.parseDatePhrase()` reassigned the other side's month onto any range side without a month word, even when `findDates()` had already resolved a relative or numeric date. `from tomorrow to 5 july` corrupted the check-in into July and rolled the real check-out a year forward; `od 12/07 do 15/08` silently changed 15 August into 15 July. The other side's month is now applied only by the existing bare-day fallback; two regressions in `DateParserTest`. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 175/175; `:app:assembleDebug` passes. No deploy performed.
- [x] **Never downgrade an encrypted backup to plaintext** (2026-11-23): the admin panel's "Encrypted backup" button reused `createBackup("")`, and `AdminViewModel` treated blank/whitespace passphrases as a request for legacy `VBACKUP1`, silently exporting guest names and phones in plaintext. Split the UI into explicit encrypted and legacy actions, added shared `BackupPassphrasePolicy` (8+ chars, at least one non-whitespace) used by the UI and `BookingBackupCodec.encodeSecure()`, and made `BookingRepository` choose plaintext only for a null passphrase so any supplied value fails validation instead of downgrading. Added policy and whitespace-passphrase regressions in `AdminPanelTest` and `Phase7HardeningTest`. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 177/177; `:app:assembleDebug` passes. No deploy performed.
- [x] **Keep explicit refusals despite correction markers** (2026-11-23): `BookingIntentDetector.confirmation()` returned `UNKNOWN` for any text containing a correction marker ("but"/"ale") before interpreting explicit yes/no answers, so a clear refusal like "No, but I want to change the dates" / "Nie, ale zmien daty" repeated the confirmation prompt and could escalate to human takeover instead of returning to `DATES`. Correction markers now only make a reply ambiguous when no explicit negative answer is present. Added EN/PL detector regressions and a `BookingStateMachineTest` case proving the refusal returns to date collection unconfirmed. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 179/179; `:app:assembleDebug` passes. No deploy performed.
- [x] **Stop child-age lists at the next slot count** (2026-11-23): the coordinated-age-list regex in `BookingEntityExtractor.CHILD_AGE` over-captured a following slot noun count, so "One child aged five and two adults" produced ages `[5, 2]` and triggered a false `INVALID_CHILD_AGE`; "Two children aged five and two adults" silently passed validation with a fabricated age 2 that was read back and persisted. The list continuation now requires a whole number and rejects numbers immediately followed by adult/child/night/room/guest slot nouns in EN/PL. Added regressions in `BookingTextParserTest` covering the false-rejection, silent-corruption, two-digit adult, night-count and Polish cases. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 180/180; `:app:assembleDebug` passes. No deploy performed.
- [x] **Bound repeated invalid-detail corrections** (2026-11-23): `BookingStateMachine.askIssue()` reset `attempts` to 0 for every validation error, and `BookingSessionUpdater` also resets attempts on any slot-bearing update, so a caller repeating a parseable but invalid value (for example "0 adults") could loop forever without reaching the bounded human takeover. Validation errors now increment the pre-update attempt count and escalate at `maxAttempts`, while a successful correction still resets attempts through the normal updater/confirmation path. Added `BookingStateMachineTest` regressions for repeated invalid adult counts reaching takeover and a valid correction resetting attempts and completing. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 182/182; `:app:assembleDebug` passes. No deploy performed.
- [x] **Ignore late barge-in after natural TTS completion** (2026-11-23): `TtsOutputRouter.play()` returned with `status=spoken` while `speaking`/`speakingToken` were still set until `render()`'s finally block, so a loud caller frame arriving in that window could be treated as barge-in, bump the generation, and drop the next queued same-call prompt. `play()` now clears `speaking` on natural completion, and `onCallerAudio()` rechecks `speaking`/token before committing a generation bump. No deterministic pure JVM timing regression added; the fix is a narrow interleaving guard. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 182/182; `:app:assembleDebug` passes. No deploy performed.
- [x] **Guard concurrent same-language speech-model downloads** (2026-11-23): `SpeechModelManager.download()` wrote to a fixed per-language cache archive and installed to the same target with no in-progress guard, so a double-tap or concurrent admin/main-console install could truncate/overwrite the shared archive, causing spurious install failure or target churn. Download now claims a per-normalized-language in-progress guard, creates the HTTP connection inside a `try/finally`, and always removes the guard/disconnects/deletes the archive on exit; concurrent same-language requests fail fast with a clear "already in progress" error. No pure JVM unit test added (Android Context/network-coupled). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 182/182; `:app:assembleDebug` passes. No deploy performed.
- [x] **Serialize STT model-install resume against call stop** (2026-11-23): `RecognitionPipeline.onModelInstalled()` checked `callInProgress/active` and called `start()` without holding the pipeline monitor, so a `CallEnded` could interleave between the guard and `start()`, resurrecting recognition with no active call and leaving `callInProgress` incorrectly true. `onModelInstalled()` is now `@Synchronized`, making the guard and resume atomic with `stop()/start()/reconfigure()/trimMemory()`. No deterministic pure JVM concurrency regression added (Android-coupled singleton). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 182/182; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve queued PCM on recoverable LocalPcmChannel start failure** (2026-11-23): `LocalPcmChannel.start()` retained pending PCM before binding, but on bind/setup failure it tombstoned the call and cleared its buffer before rethrowing; `CallAudioBridge.route()` then scheduled recovery, so greeting/queued agent PCM for the still-active call could be permanently dropped. The start-failure path now removes the tombstone and retains pending PCM, matching `detachForRecovery()` semantics. Added regressions in `PendingPcmBufferTest` and `CallAudioBridgeTest`. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 184/184; `:app:assembleDebug` passes. No deploy performed.
- [x] **Restore buffered PCM on failed LocalPcmChannel handshake flush** (2026-11-23): `LocalPcmChannel.serve()` drained pending call PCM during handshake install, then swallowed per-frame flush write failures and kept the broken connection installed; when the socket subsequently disconnected, recovery could not replay the already-drained greeting/agent PCM. Handshake flush is now atomic: on any flush failure, drained frames are restored via `PendingPcmBuffer.restoreFront()`, the connection is not installed, and the shell can reconnect to replay buffered frames. Added `PendingPcmBufferTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 185/185; `:app:assembleDebug` passes. No deploy performed.
- [x] **Abort stale post-launch call routing when ownership changes** (2026-11-23): `CallAudioBridge.route()` and `resumeRecovery()` could clear `awaitingRoute` and proceed to reset/start a stale call after a blocking helper launch if another thread claimed a newer call between the ownership check and post-launch side effects. Both paths now use `planPostLaunchRoute()` to recheck ownership, restore `awaitingRoute` for the newer claim, and bail (clearing stale recovery ownership in `resumeRecovery()`). Added `CallAudioBridgeTest` regressions. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 187/187; `:app:assembleDebug` passes. No deploy performed.
- [x] **Double-check call ownership after post-launch route gate** (2026-11-23): Closed a narrow interleaving window in `CallAudioBridge.route()` and `resumeRecovery()` where a newer call could claim ownership between the post-launch `planPostLaunchRoute()` read and `awaitingRoute` write, allowing a stale worker to proceed. Both paths now recheck `activeCallId` after clearing `awaitingRoute` and restore/bail if ownership changed. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 187/187; `:app:assembleDebug` passes. No deploy performed.
- [x] **Block low-confidence verbal confirmation from finalizing bookings** (2026-11-23): `BookingStateMachine.handleConfirmation()` now records the current STT confidence/transcript count for no-slot confirmation turns, validates the heard session, and blocks serious warnings (`LOW_CONFIDENCE`/`CONTRADICTORY_INFORMATION`) from finalizing a booking; low-confidence "yes" now repeats confirmation with bounded attempt escalation/takeover instead of completing. Added `BookingStateMachineTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 188/188; `:app:assembleDebug` passes. No deploy performed.
- [x] **Prevent in-flight recovery save from resurrecting an ended call snapshot** (2026-11-23): `CallRecoveryCoordinator` now serializes snapshot saves with the synchronous `CallEnded` clear and rechecks the active call under the same lock, so a worker that passed the stale-call guard cannot save after `CallEnded` clears the snapshot and let a quick redial reuse the ended call ID. Added `CallRecoveryCoordinatorTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 189/189; `:app:assembleDebug` passes. No deploy performed.
- [x] **Refresh admin model status after deletion** (2026-11-23): `AdminViewModel.deleteModel()` now leaves a terminal `"Not installed"` progress entry via `markModelRemoved()` instead of removing the key, so the Models screen's cached `isInstalled()` result is invalidated and stale "Installed"/enabled Delete state cannot persist after files are removed. Added `AdminPanelTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 190/190; `:app:assembleDebug` passes. No deploy performed.
- [x] **Use unique sequence keys for diagnostics log UI** (2026-11-23): Identical diagnostic records created in the same millisecond could collide on the Compose key `at-tag-message` and crash the admin Diagnostics screen. `DiagnosticEntry` now carries a monotonic `seq`, `DiagnosticsLog.record()` assigns it, and `AdminApp` keys log rows by `seq`. Added `DiagnosticsLogTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 191/191; `:app:assembleDebug` passes. No deploy performed.
- [x] **Refresh setup-console control labels from live preferences** (2026-11-23): `MainActivity` initialized language/TTS/TTS-fallback button labels once, so admin changes could leave stale labels that contradicted the status text and made taps appear inverted. Added `formatMainControlLabels()` and `refreshControlLabels()`; `render()` and each control now derive all three labels from current preferences. Added `MainControlLabelsTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 192/192; `:app:assembleDebug` passes. No deploy performed.
- [x] **Preserve admin restore form on failed restores** (2026-11-23): `DashboardScreen` cleared the pasted backup and passphrase immediately after invoking the async `restoreBackup()`, so a failed restore (e.g. mistyped passphrase) destroyed the input and forced a re-paste. `AdminViewModel.restoreBackup()` now reports its outcome via an `onComplete(success)` callback delivered on the main thread, and `restoreFieldsAfterAttempt()` clears the fields only on success. Added `AdminPanelTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 193/193; `:app:assembleDebug` passes. No deploy performed.
- [x] **Keep `CallRecovered` TTS status from being clobbered** (2026-11-23): `TtsOutputRouter` wrote `"ready (call recovered)"` on the event thread immediately after `resetForCall()` queued a worker task that always overwrote `status` with the plain base value, so recovery state never appeared in diagnostics. The recovered flag now flows into the single worker-task status write via `resetForCall(recovered = true)`. Added `TtsPipelineTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 194/194; `:app:assembleDebug` passes. No deploy performed.
- [x] **Restore only unwritten PCM on partial handshake-flush failure** (2026-11-23): `LocalPcmChannel.serve()` used `drained.all { write }` but requeued the entire drained list on failure, so frames already delivered before a mid-flush socket break were replayed to the caller on helper reconnect (up to ~20 s of duplicated greeting). Added `firstFailedWriteIndex()` and now `restoreFront()` only the unwritten suffix. Added `LocalPcmChannelTest` and `PendingPcmBufferTest` regressions. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 197/197; `:app:assembleDebug` passes. No deploy performed.
- [x] **Stop guest-name extraction at following phone labels** (2026-11-23): The greedy `GUEST_NAME` capture plus a `NAME_STOPWORDS` list missing contact-field tokens meant `"My name is John Smith, phone 600 100 200."` stored `guestName = "john smith phone"` (Polish equivalent with `telefon`), which could be confirmed and saved. Added `telefon`/`numer`/`phone`/`number`/`mobile`/`contact` to the stopwords and a `BookingTextParserTest` regression for both languages. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 198/198; `:app:assembleDebug` passes. No deploy performed.
- [x] **Adopt admin LAN endpoint changes in the setup console** (2026-11-23): `MainActivity` set the LAN TTS endpoint field only once, so after admin changed it the console still held the old URL and "Save LAN TTS URL" silently reverted the admin value. Added `syncedPreferenceField()` and resume-time resync that adopts the stored value only when the field still holds what was last synced/saved, preserving unsaved local edits; save now normalizes the field to the trimmed value. Added `MainControlLabelsTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 199/199; `:app:assembleDebug` passes. No deploy performed.
- [x] **Treat zero STT confidence as weak, not unknown** (2026-11-23): `SlotValidator` used `confidence > 0f` to decide whether to emit the LOW_CONFIDENCE warning, so a non-null `sttConfidence = 0.0f` was treated as "no signal" and `BookingStateMachine.handleConfirmation()` finalized a booking on a zero-confidence "yes". The warning now fires whenever confidence is below the threshold and any confidence signal exists (non-null STT or positive extraction), leaving truly signal-less restored sessions confirmable. Added `SlotValidatorTest` and `BookingStateMachineTest` regressions. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 201/201; `:app:assembleDebug` passes. No deploy performed.
- [x] **Clear stale playback before the manual test tone** (2026-11-23): `Phase0LocalAgent.playTestTone()` sent 25 tone frames followed by a `TYPE_CLEAR`; the shell's `pumpLoop` then cleared the playback queue and flushed `AudioTrack`, wiping the tone so the debug button produced silence or a click instead of ~0.5 s of audio. Added `testToneWritePlan()` so CLEAR is written first and the order is unit-testable; added `Phase0LocalAgentTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 202/202; `:app:assembleDebug` passes. No deploy performed.
- [x] **Replay queued prompts across TTS reconfiguration** (2026-11-23): `VoiceAgentApplication.reconfigureTts()` swapped the bus to a new `TtsOutputRouter` and immediately called `previous.shutdown()`; `stopCurrent()` bumps generation, so any prompt already queued on the old router (e.g. a greeting during a call when settings changed) was silently dropped and never replayed. Added pending-prompt tracking to `TtsOutputRouter` and `transferPendingTo(next)`, which captures queued-but-not-started texts, shuts the old router down, and re-enqueues them on the new router. The handoff is non-blocking (no `awaitIdle()` on the caller thread), so the admin Compose `setTts()` click path cannot freeze. `reconfigureTts()` now warms the new router then transfers. Added `TtsPipelineTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 203/203; `:app:assembleDebug` passes. No deploy performed.
- [x] **Enforce the commit invariant at the persistence boundary** (2026-11-23): `BookingRepository.commit()` relied on `BookingPersistenceCoordinator` to check preconditions, so any other caller could persist a `status=CONFIRMED` row with `confirmedAt=null` and decrement inventory from a session that was not `COMPLETED`/`confirmed`. Added an early guard in `BookingRepository.commit()` that rejects such sessions before any insert/reservation; valid commits are unaffected. Added `PersistenceTest` regression (and made the recording DAO's reserve result configurable for the positive case). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 204/204; `:app:assembleDebug` passes. No deploy performed.
- [x] **Parse Polish instrumental child counts** (2026-11-23): "Dwoje dorosłych z jednym dzieckiem" normalizes to "2 doroslych z 1 dzieckiem"; the child regexes listed only `dzieci|dziecka|dziecko`, so neither `CHILDREN` nor `CHILD_SINGULAR` matched and the implicit-zero heuristic set `children = 0`. A plain "Tak" could then confirm a booking that silently dropped the child (or a given age caused a false `INVALID_CHILD_AGE` loop). Added the `dzieckiem` / `dziecmi` instrumental forms to `CHILDREN`, `CHILD_WORD`, and the coordinated-age slot-noun guard, so numbered counts parse correctly and an uncounted "z dziećmi" leaves children unknown (prompting a question) instead of assuming zero. Added `BookingTextParserTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 205/205; `:app:assembleDebug` passes. No deploy performed.
- [x] **Block audio recovery for a displaced call** (2026-11-23): when a call-waiting call B arrived in RINGING, `LocalCallSessionManager` switched `current` to B, but `CallAudioBridge.activeCallId` still named A (`syncCallAudio` has no RINGING case and displacement emits a `CallEnded` with no call ID). Recovery/watchdog guards checked only `activeCallId`, so a scheduled `resumeRecovery(A)` could rebind the helper and PCM channel to A while the dialogue belonged to B. Added pure `canRecoverAudioForCall()` requiring both the session owner and the bridge claim to match, and gated `checkHelperHealth`, `recover`, `attemptRecovery`, and `resumeRecovery` (including the post-launch check). Added `CallAudioBridgeTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 206/206; `:app:assembleDebug` passes. No deploy performed.
- [x] **Clear the biometric toggle when removing the admin PIN** (2026-11-23): `AdminGuard.clear()` persists `adminBiometricEnabled = false`, but the Security screen's "Remove PIN protection" button reset only the local PIN field. With a biometric sensor available the switch stayed visibly checked, and saving a new PIN wrote the stale `true` back, silently re-enabling biometric unlock without the user toggling it again. Added the pure `clearedSecurityFields()` helper (PIN + biometric) used by the clear button and an `AdminPanelTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 207/207; `:app:assembleDebug` passes. No deploy performed.
- [x] **Stop normal slot progress from exhausting the retry budget** (2026-11-23): `SlotValidator` reports `MISSING_*` codes for ordinary partial progress, but `BookingStateMachine.askIssue()` incremented `attempts` for every validation error. Because `handleData()` passes the pre-update attempt count into `continueFlow`, the `attempts = 0` reset in `BookingSessionUpdater.apply()` was bypassed, so a caller supplying dates, then guests, then a name (phone still missing) hit `HUMAN_TAKEOVER` after three perfectly valid turns and the call ended with no booking. `askIssue()` now treats `MISSING_*` codes as routing prompts rather than failed turns, while parseable-but-invalid details still count toward the bounded takeover. Added a `BookingStateMachineTest` regression covering progressive collection through `CONFIRMATION` and `COMPLETED`. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 208/208; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reject plaintext restores when a passphrase is supplied** (2026-11-23): `BookingBackupCodec.decodeAny()` called `decode(text)` for a `VBACKUP1` header regardless of the supplied passphrase. A stale passphrase left in the restore form after a failed `VBACKUP2` restore (the form deliberately preserves it) would be silently ignored, so pasting a plaintext backup restored all tables with no passphrase check — the mirror image of the already-blocked plaintext downgrade on backup creation. `decodeAny()` now requires a null/blank passphrase for the legacy `VBACKUP1` path; null/blank still works, and a non-blank passphrase yields a clear error. Added a `Phase7HardeningTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 209/209; `:app:assembleDebug` passes. No deploy performed.
- [x] **Apply CLEAR on the playback thread** (2026-11-24): `CallAudioEngine.pumpLoop` handled `TYPE_CLEAR` by clearing the queue and calling `track.pause()/flush()/play()`, but `track.write()` runs on a separate `playbackLoop`. A frame playbackLoop had already dequeued was invisible to `queue.clear()` and could be written *after* the flush, so stale agent audio leaked past every CLEAR (barge-in, `stopCurrent()`, and the test-tone pre-clear). CLEAR is now an in-band `PlaybackItem.Clear` appended by pumpLoop and handled by playbackLoop, so the flush sits between pre-CLEAR writes and later audio. Added pure `planPlaybackActions()` plus `CallAudioEngineTest` regressions for the forced interleaving and queued-PCM drop. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 211/211; `:app:assembleDebug` passes. No deploy performed.
- [x] **Resolve bare range days against the sibling date** (2026-11-24): in `DateParser`, a bare day in a range ("od 30 grudnia do 2" / "od 12 do 15 lipca 2028") was resolved with `makeDate(..., year = null, today)`, ignoring the other side's month/year. "30 grudnia do 2" became a 338-night stay (the generic checkout roll jumped a whole year), and an explicit year on the named side was dropped for the bare side. Bare sides now inherit the sibling's month and year; when the checkout is bare with an earlier day, it advances to the next month (30 Dec -> 2 Jan), while a bare check-in keeps the same month so the existing next-year roll for "od 15 do 12 lipca" still applies. Added two `DateParserTest` regressions. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 213/213; `:app:assembleDebug` passes. No deploy performed.
- [x] **Forward late TTS dispatches after a handoff** (2026-11-24): `VoiceAgentEventBus.emit()` snapshots listeners before dispatching, so a `ResponseGenerated` captured while the old TTS router was still subscribed could be dispatched to it after `reconfigureTts()` called `transferPendingTo()` and shut its worker down. `speak()` then hit a `RejectedExecutionException` that `emit()`'s `runCatching` swallowed, so the prompt was never spoken by either router. `TtsOutputRouter` now records a `transferTarget` under its `pending` lock and forwards late `speak()` calls to the successor (with the enqueue and target check made atomic against the handoff). Added a `TtsPipelineTest` regression that blocks an earlier listener in an emit snapshot, hands off, then releases it. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 214/214; `:app:assembleDebug` passes. No deploy performed.
- [x] **Bind the PCM handshake to its call** (2026-11-24): `LocalPcmChannel.serve()` authenticated a shell connection using only the app-wide token. Because `CallAudioBridge.route()` installs the channel for call B before the shell engine is restarted for B, a stale shell session for call A could reconnect during that window with the valid token and be installed as B's connection — leaking A's downlink into B's dialogue and B's agent audio onto A's uplink. The handshake now carries both token and call ID (`encodeHandshake` / `handshakeAccepted` in `PcmFraming`), and `serve()` rejects a mismatch. Added three `PcmFramingTest` regressions (stale call, corrupt/legacy payloads, framed round trip). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 217/217; `:app:assembleDebug` passes. No deploy performed.
- [x] **Reject overflowing recovery snapshot timestamps** (2026-11-24): `RecoveryCallMatcher.preferredCallId()` guarded snapshot freshness with `abs(now - snapshot.updatedAt)`. For a corrupt/tampered `updatedAt = Long.MIN_VALUE`, the subtraction overflows and `abs(Long.MIN_VALUE)` is still negative, so the age check passed and a stale call ID was reused — restoring the wrong dialogue instead of greeting a fresh call. Non-positive timestamps are now rejected before the subtraction. Added a `RecoveryCallMatcherTest` regression covering `Long.MIN_VALUE`, `-1`, and `0`. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 218/218; `:app:assembleDebug` passes. No deploy performed.
- [x] **Treat empty TTS audio as a failed synthesis** (2026-11-24): `TtsResult.ok` was just `audio != null`, so a 200 OK LAN response with an empty body (or a zero-length WAV `data` chunk) was reported as spoken speech — the router skipped fallback engines, cached the empty audio, and the caller heard silence with a "spoken" status. `ok` now requires non-empty PCM, a `TtsResult.success()` factory rejects empty audio at all three engine boundaries, and warm-up no longer caches empty renders. Added two `TtsPipelineTest` regressions (pure success semantics plus router fallback to the next engine). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 220/220; `:app:assembleDebug` passes. No deploy performed.
- [x] **Retain out-of-range child ages for correction** (2026-11-24): `BookingEntityExtractor` silently filtered extracted child ages to `0..17`, so "one child aged 18" produced no age, `SlotValidator.INVALID_CHILD_AGE` was unreachable from speech, and the booking could proceed to confirmation with the detail missing. The filter is removed; the validator now raises the issue and the state machine routes back to `GUESTS_AND_ROOMS` with the localized correction prompt (bounded by the existing retry logic). Added a `BookingTextParserTest` regression (EN/PL) and a `BookingStateMachineTest` regression proving confirmation is blocked. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 222/222; `:app:assembleDebug` passes. No deploy performed.
- [x] **Stop advertising a dying shell helper as healthy** (2026-11-24): `ShellServerMain.handle()` acknowledged `exit` with `ok:true` while shutdown ran asynchronously (`engine.stop()` + 200 ms + `exitProcess`). The helper kept answering `ping` with a matching version during that window, so `ShellLauncher.ensureRunning()`/restart paths saw `Result.Running` and skipped launching a replacement; recovery then sent `start` to a dead port and burned a bounded retry. An atomic exit gate now sets `exiting` when `exit` is accepted and refuses every later command with `ok:false`, so `ShellClient.isRunning()` fails and the launcher replaces the helper. Added a pure `controlDecision()` helper plus `ShellControlPolicyTest`. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 224/224; `:app:assembleDebug` passes. No deploy performed.
- [x] **Honor English locale variants as detection fallback** (2026-11-24): `LanguageDetector.detect()` recognized only an exact allow-list (`"en"`, `"en-us"`, `"english"`) when transcript markers were inconclusive, so a normal Android tag like `en-GB` (or `en_US`, `en-AU`) silently fell back to Polish. Spoken English numbers were then normalized with the Polish parser and lost, making the agent re-ask for details. The fallback now uses `startsWith("en")`, matching `PreferenceValues.language()` and `ConversationPrompts.isPolish()`. Added a `BookingTextParserTest` regression covering `en-GB`/`en_US` (with a Polish marker still winning over the hint). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 225/225; `:app:assembleDebug` passes. No deploy performed.
- [x] **Cancel overlapping DTMF sequences** (2026-11-24): `CallCommandController.playDtmfSequence()` had no cancellation, so two keypad taps inside the 120 ms tone window produced crossing callbacks: the first sequence's delayed `stopDtmfTone()` cut off the digit the second sequence had just started (and callbacks kept firing after hangup/reject). Extracted a pure `DtmfSequencer` with a generation token: every new command or HANGUP/REJECT bumps it, and both delayed callbacks plus the `isCurrent()` check abort stale work. Added `DtmfSequencerTest` with a virtual-clock scheduler covering multi-digit playback, overlapping taps, hangup cancel, and a displaced call. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 229/229; `:app:assembleDebug` passes. No deploy performed.
- [x] **Honor configured LAN TTS read timeout on health checks** (2026-11-24): `LanTtsEngine.initialize()` set `connection.readTimeout = connectTimeoutMs` (1.5 s) while `synthesize()` correctly used the configured `readTimeoutMs` (TTS settings, default 8 s). A healthy LAN server that took longer than the connect timeout to answer `/health` (e.g. first-request model warm-up) was reported unavailable and the router fell back to recordings even though synthesis would have worked. Health checks now use `readTimeoutMs`. Added `LanTtsEngineTest` with a loopback socket server (slow 200 response plus a 503 guard). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 231/231; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make room-type normalization locale independent** (2026-11-24): `RoomInventoryAllocator.effectiveType()` called `lowercase()` with the device default locale. Under `tr_TR`, `SUITE` lowercased to `suıte` (dotless i), so committed bookings found no inventory row, capacity checks failed, and admin edits could create a duplicate room type. It now uses `lowercase(Locale.ROOT)`, matching other normalization in the codebase. Added a `PersistenceTest` regression that switches the default locale to Turkish and checks both `effectiveType()` and `check()`. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 232/232; `:app:assembleDebug` passes. No deploy performed.
- [x] **Make the manual test tone phase continuous** (2026-11-24): `Phase0LocalAgent.toneFrame()` regenerated a 440 Hz sine with a fresh local index for every 20 ms frame. Since 320 samples is 8.8 cycles, the waveform ended mid-cycle and jumped back to zero at each boundary, producing an audible click roughly every 20 ms instead of a continuous tone. Extracted `testToneFrameAt(startSample)` (pure, JVM-testable) and advanced an absolute sample offset as frames are queued. Added `Phase0LocalAgentTest` regressions asserting every concatenated sample matches the continuous sine and that the boundary delta is small. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 234/234; `:app:assembleDebug` passes. No deploy performed.
- [x] **Warn on equal check-in/check-out instead of rolling a year** (2026-11-24): `DateParser` used `!checkOut.isAfter(checkIn)` to decide whether the checkout was missing a year, so an equal endpoint (e.g. "from tomorrow to 5 july" with today = 4 July) was silently advanced a full year — a 365-night stay with no nights value and no warning. Year adjustment is now limited to a strictly earlier checkout; equality falls through to the existing "departure date is not after arrival date" warning. Added a `DateParserTest` regression. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 235/235; `:app:assembleDebug` passes. No deploy performed.
- [x] **Do not commit a booking on a separated refusal** (2026-11-24): `BookingIntentDetector.negatedPositivePhrases()` only recognized a hard-coded, immediately adjacent negation (`not`, `don t`, `nie`, ...). "I won't confirm." / "I don't want to confirm." / "I don't think that's correct." therefore matched the `confirm` affirmative with no negation and were classified YES, so the state machine completed and committed the booking against an explicit refusal. The negation prefix now includes `won t`, `would not`, `never`, etc. and tolerates up to five bounded filler words before the affirmative. Added `BookingIntentDetectorTest` regressions (including affirmative-with-filler guards) and a `BookingStateMachineTest` case proving "I won't confirm." leaves the session unconfirmed. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 238/238; `:app:assembleDebug` passes. No deploy performed.
- [x] **Speak cross-language replies in the reply language** (2026-11-24): `ResponseGenerated` carried only text, so `TtsOutputRouter` resolved speech language from the configured provider even after `LanguageDetector` had switched the session to the other language. On a Polish-configured device, an English transcript produced an English prompt that was synthesized with the Polish engine (or dropped, since no Polish recording matched). The event now carries the reply language, `BookingAgent` fills it from `reply.session.language`, and `TtsOutputRouter.speak(text, language?)` resolves it once at enqueue and preserves it through `transferPendingTo()` and late forwarding. Added `TtsPipelineTest` regressions for a cross-language transcript and for handoff with an explicit language. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 240/240; `:app:assembleDebug` passes. No deploy performed.
- [x] **Keep late call events on the TTS successor during reconfiguration** (2026-11-24): an `emit()` snapshot taken before a TTS swap could deliver `CallEnded`/`CallStarted` only to the retired router. Its shutdown then no longer cancelled prompts already replayed onto the new router, so a queued prompt could be spoken after hangup or into the next call. `beginHandoff()` now marks the successor before the bus swap, `onEvent()` forwards late dispatches to it, and replay is skipped when the successor's generation changed during the handoff. Added two `TtsPipelineTest` regressions (late `CallEnded` after handoff, and `CallEnded` during handoff). `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 242/242; `:app:assembleDebug` passes. No deploy performed.
- [x] **Complete short AudioTrack writes before the next frame** (2026-11-24): `playbackLoop` treated any non-negative `AudioTrack.write()` result as a full 640-byte frame. Android may report a short transfer (notably after `flush()` from CLEAR), so the remaining bytes were discarded, shifting sample alignment and producing a gap/click after every barge-in or TTS stop. Extracted a pure `writeEntireChunk()` helper that writes the remainder at the correct offset, rejects negative error codes and zero progress, and added `CallAudioEngineTest` regressions for short/full/zero/error writes. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 245/245; `:app:assembleDebug` passes. No deploy performed.
- [x] **Stop phone extraction from absorbing the next slot's number** (2026-11-24): the phone regexes allowed whitespace before their final digit, so "Telefon 600 100 200, dwa pokoje." / "Phone 600 100 200, two rooms." produced `6001002002` — the room count was appended to the contact number and still passed digit-count validation. The final digit now must be adjacent to the preceding digit in both anchored and loose patterns. Added a `BookingTextParserTest` regression that failed with `6001002002` before the fix and checks both languages plus the loose path. `:app:lintDebug` 0 errors / 17 warnings / 1 hint; `:app:testDebugUnitTest` 246/246; `:app:assembleDebug` passes. No deploy performed.

Recommended architecture: Android-first, offline-capable

Polish + English

My recommendation is to transform the existing application into a **standalone Android hotel receptionist**, with all voice processing, conversational logic, booking extraction, configuration, and booking storage running directly on the Android device.

The application should not require a Python backend, Node.js server, cloud LLM, or external STT service.

The only optional network dependency should be an external TTS engine running on the hotel's local network.

There is also an important architectural opportunity: **you do not need an LLM to build the initial booking agent.** A deterministic conversational state machine combined with a good speech recognition engine and a language-aware date/number parser will be considerably lighter and more predictable for hotel reservations.

# **1. Assessment of the existing repository**

Repository: [michalfrackowiak/hotel-voice-agent](https://github.com/michalfrackowiak/hotel-voice-agent?utm_source=chatgpt.com)

The public repository currently describes an OpenLine-based Android telephony gateway.

The documented architecture contains these Android components:

| Package      | Existing responsibility                                    |
| ------------ | ---------------------------------------------------------- |
| `telecom/`   | InCallService, call registry and call commands             |
| `transport/` | Server connection, foreground service and health reporting |
| `shell/`     | Wireless debugging pairing and helper process              |
| `audio/`     | Call audio capture and playback                            |
| `config/`    | QR pairing and connection credentials                      |
| `protocol/`  | Communication protocol shared with the server              |

The application currently connects to an OpenLine server, streams call audio, and receives call commands. Its Android README also describes how the audio helper uses shell-level permissions to capture and inject cellular call audio.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://raw.githubusercontent.com\&sz=32)

GitHub+1



## **1.1 What should be retained**

I would preserve the following existing functionality:

- `telecom/`: incoming call handling and call lifecycle.
- `shell/`: Wireless debugging and the local helper process.
- `audio/`: cellular call audio capture and injection.
- Relevant device compatibility and call-state handling.

These are the most difficult pieces of the existing application and should not be rewritten unnecessarily.

## **1.2 What should be removed**

The following functionality should become unnecessary:

- Remote server connection and WebSocket transport.
- Server pairing and QR configuration.
- API keys and remote authentication.
- Remote call processing.
- Server-dependent agent orchestration.
- Remote transcript delivery.
- Backend-dependent booking management.

The existing server can remain available as a development/testing tool, but it should not be required to operate the final APK.

**Important Android limitation**

The existing implementation uses a local helper launched through Wireless debugging because ordinary Android applications cannot directly capture or inject cellular-call audio.

The documented approach uses shell permissions including `CAPTURE_AUDIO_OUTPUT` and `MODIFY_PHONE_STATE`.

Consequently, I recommend preserving this mechanism during the first refactoring stage. Removing it would require proving an alternative audio implementation on the actual target devices.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://raw.githubusercontent.com\&sz=32)

GitHub+1



Another important consideration: the repository currently describes the OpenLine gateway rather than a complete hotel reservation application. The booking conversation engine, parser, database and admin functionality should therefore be treated as new application functionality unless they already exist in source files not reflected in the public documentation.

# **2. Proposed target architecture**

The application should become a single self-contained Android system.

## **Target architecture**

**Incoming cellular phone call**

SIM card / mobile network

**Android Telecom**

InCallService · CallController · Call lifecycle

**Local Call Audio Bridge**

Existing shell helper · PCM audio · Playback

## **Local Voice Agent Engine**

**VAD / Speech Detection**

Identify when the caller starts and stops speaking

**Local STT Engine**

Polish / English transcription

**Text Processing & Parser**

Extract dates, nights, people, rooms and names

**Booking Dialogue Engine**

Conversation state machine and booking validation

**SQLite Booking Database**

Room reservations, call sessions and hotel settings

**Speech output**

Recorded audio

Local TTS

LAN TTS

**Audio returned to telephone call**

Local playback through the existing helper

**Local administration panel**

Hotel configuration, booking management, model selection, language settings, TTS configuration, diagnostics and database management.

All application components run on the Android device. Only the optional LAN TTS adapter communicates with another machine.

This architecture eliminates the operational dependency on the OpenLine server.

# **3. Technology stack**

I recommend keeping the technology stack relatively small.

| Component             | Recommended technology                     |
| --------------------- | ------------------------------------------ |
| Language              | Kotlin                                     |
| UI                    | Jetpack Compose                            |
| Architecture          | MVVM / Clean Architecture                  |
| Call management       | Android Telecom / InCallService            |
| Audio processing      | Existing OpenLine audio bridge             |
| Audio format          | 16 kHz mono PCM                            |
| VAD                   | Silero VAD or lightweight energy-based VAD |
| STT                   | Vosk or Sherpa-ONNX                        |
| Text parser           | Kotlin rules and locale-specific parsers   |
| Dialogue engine       | Deterministic state machine                |
| Database              | SQLite + Android Room                      |
| Configuration         | DataStore                                  |
| Model management      | Local model files + download manager       |
| TTS                   | Recorded audio / optional Piper / LAN TTS  |
| Background processing | Android foreground service                 |
| Admin panel           | Jetpack Compose                            |

I would avoid introducing a large dependency-injection framework, backend framework, or cloud AI SDK.

The voice agent should be an Android application, not a miniature distributed system.

# **4. STT engine selection**

Critical component

The transcription engine is the most important AI component in this project.

The system must support:

- Polish speech recognition.
- English speech recognition.
- Telephone-quality audio.
- Numbers expressed as words.
- Spoken dates.
- Names and surnames.
- Partial transcription.
- Offline operation.
- Low memory consumption.

There are two particularly interesting approaches.

## **4.1 Option A: Vosk — recommended initial baseline**

[OSCAR Hub | Service Catalog](https://images.openai.com/static-rsc-4/Hi1RWhdSZMkMu1KQlVniKPVyLW3i0zxUM6cPqPhpanemWq1HE9PIE61HC5M0363UHObUHGMK2PvLs4V9Lyy8zvNBaVweBAb4AXFBlIRuMtzg1Su7EMLTIgFfOQwJm9F9qM5se55k-2epxq78CHxPTj0W8Fb1V5ZTW4iprmBU8zU?purpose=inline)

**Vosk**

Lightweight · Offline · Streaming recognition

[Official project](https://alphacephei.com/vosk/?utm_source=chatgpt.com)

Vosk provides separate lightweight Polish and English models.

| Model                         | Download size |
| ----------------------------- | ------------- |
| `vosk-model-small-pl-0.22`    | 50 MB         |
| `vosk-model-small-en-us-0.15` | 40 MB         |
| **Total**                     | **90 MB**     |

The project documentation describes its small models as suitable for mobile devices, with approximately 300 MB runtime memory requirements. The Polish model has published word error rates of 18.36% on Common Voice and 16.88% on MLS, although these figures are not representative of hotel telephone calls.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://alphacephei.com\&sz=32)

alphacephei.com+1



Advantages:

- Small models.
- Offline recognition.
- Streaming transcription.
- Partial transcription results.
- Easy language-specific model selection.
- Suitable for a constrained conversational vocabulary.

Disadvantages:

- Two different language models.
- Telephone speech accuracy requires validation.
- Small models may struggle with names and unusual expressions.

**My recommendation:** Start with Vosk and explicitly select Polish or English at the beginning of a conversation. Load only the required model.

## **4.2 Option B: Whisper Tiny — multilingual alternative**

[研究人员称OpenAI的Whisper转录工具存在幻听问题 - AI 人工智能 - cnBeta.COM](https://images.openai.com/static-rsc-4/y17MPtmMC8ZrAuBD_7OIM8jZLogxviE0WMmMkpRWpnSeRZL8x2ZuuuO_Jq3GhHNzLrdijc-BszwQiCAbsqVf-ZQJmgKtxOxgiYG2s02kv6ytEwF4iDwrOs31RVQK5Yvz9cYAv6ItxE6RItlQFTE08G1V6xutAPE739vRtT7xV70?purpose=inline)

**Whisper**

Multilingual · Offline inference · Larger computational requirements

[whisper.cpp](https://github.com/ggml-org/whisper.cpp?utm_source=chatgpt.com)

Whisper Tiny multilingual has a published model size of approximately 75 MiB. It can handle multiple languages using one model rather than requiring separate language-specific models.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



Advantages:

- One model for Polish and English.
- Multilingual recognition.
- Less dependency on explicit language selection.
- Good candidate for more challenging utterances.

Disadvantages:

- More demanding inference.
- Typically works with captured speech segments rather than a genuinely streaming transducer.
- May introduce additional response latency.

## **4.3 Option C: Sherpa-ONNX as the speech runtime**

[GitHub - k2-fsa/sherpa-onnx: Speech-to-text, text-to-speech, speaker diarization, speech enhancement, source separation, and VAD using next-gen Kaldi with onnxruntime without Internet connection. Support embedded systems, Android, iOS, HarmonyOS, Raspberry Pi, RISC-V, RK NPU, Axera NPU, Ascend NPU, x86_64 servers, websocket server/client, support 12 programming languages · GitHub](https://images.openai.com/static-rsc-4/9Vj07KxSmFDqP2iZJauRG2nljlVqpIhA91AfC-EsY-unNq81g80bsu31UpQycVlsjlGzmdOdCs-lG0XX3MaoZLg_0yfocmr5fMRRN0QANWQsF6MKnk9kHiGx6Uy4W2gIOz_WuSWseZB7CtNOevx5hxEFeclQZqrU4oLu1elVp_o?purpose=inline)

**Sherpa-ONNX**

Android / Kotlin / ONNX Runtime

[GitHub repository](https://github.com/k2-fsa/sherpa-onnx?utm_source=chatgpt.com)

This is an attractive alternative if you want one consistent native runtime for speech recognition, VAD and optional speech synthesis.

It supports Android, Kotlin, offline recognition and synthesis, including ARM64 devices.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2



It is important to select models from its supported model catalog rather than assuming every Vosk model is directly compatible.

### **My STT recommendation**

## **Recommended initial configuration**

**STT**

Primary

Vosk Polish + Vosk English, with on-demand model loading.

**Alternative backend**

Whisper Tiny multilingual, tested on actual cellular-call audio.

**Architecture requirement**

Define a common `SpeechRecognitionEngine` interface so you can replace the implementation without changing the dialogue engine.

The final choice should be determined by real telephone-call recordings, not microphone demonstrations.

# **5. TTS architecture: prerecorded audio + optional synthesis**

I would deliberately avoid making neural TTS mandatory.

For this application, the most practical approach is a hybrid output engine.

## **5.1 Prerecorded audio**

Record the most frequently used expressions in both languages.

[Mastering the Hotel Receptionist Answering Phone Calls Script for Exceptional Guest Service](https://images.openai.com/static-rsc-4/-sX_7dw8ESqrhiVhV1zNSdoF9Kmw8mPqYoycw3fBjWCRaXY8Us2w6Wgeet932fxtT1uT4w446e2DnhMFcaChGoclg-L4VGuuHA6MikdU0cmSrDtg5HHvzO7Z1vxuoBR3bKfXOePj0kIAaCidCoYA74zGnbkMhexrTwHVToKl_ME?purpose=inline)

**Polish audio**

Natural Polish receptionist voice.

[内江万达嘉华酒店 点评、优惠和照片 2026 - Expedia](https://images.openai.com/static-rsc-4/pNCpP-YGrZ3SrwFXsw2oWrzFoclioPvWTWx_wdKv8u590ilb7J_S9Ub_mjB1jzokXExIyKon4HuapEGFdHNLgLFwG9HhcusZ4YDmgxVM5ifYRzm5NfwyHa_ZEtpbaYWb8pOLd_zzUBTjCvcOCCdJ0ycYXPcR6mLf3sGoiH6Q1is?purpose=inline)

**English audio**

Natural English receptionist voice.

Examples:

| Polish                                              | English                             |
| --------------------------------------------------- | ----------------------------------- |
| Dzień dobry, w czym mogę pomóc?                     | Good morning, how may I help you?   |
| Na jakie daty chcieliby Państwo zarezerwować pokój? | What dates would you like to book?  |
| Ile osób będzie przebywać w pokoju?                 | How many guests will be staying?    |
| Proszę chwilę poczekać.                             | Please wait a moment.               |
| Czy mogę potwierdzić szczegóły rezerwacji?          | May I confirm your booking details? |
| Dziękujemy za telefon.                              | Thank you for calling.              |

Benefits:

- Almost zero inference overhead.
- Predictable response latency.
- Natural voice quality.
- Consistent pronunciation.
- No TTS model loading.

The disadvantage is that dynamic sentences still need to be generated.

For example:

> Rezerwacja od dwunastego do piętnastego lipca dla dwóch osób.

Recording every possible combination is impractical.

## **5.2 Local TTS engine**

For dynamic speech, introduce a pluggable TTS interface.

Potential implementations:

- Android TextToSpeech with verified offline voices.
- Piper voices running through Sherpa-ONNX.
- Another compatible local neural TTS implementation.

Sherpa-ONNX publishes Android synthesis support and Piper-based Polish voice variants, including `pl_PL-gosia-medium` and other choices. Model licensing should be checked individually.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://k2-fsa.github.io\&sz=32)

sherpa 1.3 documentation+1



## **5.3 External TTS on the local network**

This is a feature I would explicitly design into the first architecture.

Example configuration:

**TTS configuration**

Active provider

Configurable

Prerecorded audio (recommended default)

Android system TTS

Local Piper / Sherpa-ONNX

External LAN TTS engine

Use prerecorded audio when synthesis fails

&#x20;Copy configuration example

The production implementation should expose a common contract:

```
interface TtsEngine {

    suspend fun initialize(
        language: String
    )

    suspend fun synthesize(
        text: String,
        language: String
    ): AudioData

    suspend fun stop()

    suspend fun release()

}
```

The LAN implementation should support:

- Configurable HTTP endpoint.
- Polish and English language parameters.
- Audio returned as WAV or PCM.
- Connection and response timeouts.
- Health checks.
- Fallback to local prerecorded audio.
- Optional response caching.
- Secure credential storage.

**Recommended speech-output strategy:**

1. Prerecorded audio for fixed conversational phrases.
2. Local or system TTS for dates, numbers and names.
3. LAN TTS as an optional provider.
4. Automatic fallback when the external engine is unavailable.

This gives you control over performance without locking the application into a particular TTS model.

# **6. Hotel booking conversation engine**

Core business functionality

This is where I would invest most of the development effort.

I recommend implementing a deterministic booking state machine rather than using an LLM.

The application needs to collect a relatively small number of structured fields.

## **6.1 Supported booking scenarios**

The initial version should support the following information:

| Booking field        | Example                           |
| -------------------- | --------------------------------- |
| Language             | Polish / English                  |
| Check-in             | 12 July 2027                      |
| Check-out            | 15 July 2027                      |
| Number of nights     | 3                                 |
| Adults               | 2                                 |
| Children             | 1                                 |
| Rooms                | 1                                 |
| Room type            | Double room                       |
| Guest name           | John Smith                        |
| Telephone            | Caller number or confirmed number |
| Special requirements | Parking, breakfast, etc.          |

Not every field needs to be requested in every scenario.

For example, the caller may provide several pieces of information in one sentence.

The parser should extract whatever it can and ask only for missing or ambiguous details.

## **6.2 Booking state machine**

## **Conversation workflow**

1. **Greeting**

   Introduce the hotel receptionist, disclose that it is an automated assistant and select the language.
2. **Booking intent**

   Identify whether the caller wants a new booking, modification, cancellation or information.
3. **Dates**

   Extract arrival and departure dates, then calculate nights.
4. **Guests and rooms**

   Extract adults, children, room count and room preferences.
5. **Guest details**

   Collect and verify the guest's name and contact details.
6. **Validation**

   Check dates, minimum stay, capacity, room types and configured policies.
7. **Confirmation**

   Read all booking details back to the caller and ask for explicit confirmation.
8. **Database persistence**

   Save the booking or booking request and assign a unique reference.
9. **Closing**

   Provide confirmation or explain that the request requires staff review.

## **6.3 Booking state implementation**

An example domain model:

```
data class BookingSession(
    val language: Language,
    val state: BookingState,

    val checkIn: LocalDate?,
    val checkOut: LocalDate?,

    val adults: Int?,
    val children: Int?,
    val rooms: Int?,

    val roomType: String?,
    val guestName: String?,
    val phoneNumber: String?,

    val specialRequests: String?,

    val confidence: Float,
    val confirmed: Boolean
)
```

The conversation engine should maintain this object throughout the call.

It should never ask the customer to repeat information that has already been understood and validated.

# **7. Polish and English input text parser**

This deserves a separate module.

Traditional regex-based parsing alone is insufficient for Polish because spoken dates and numbers have multiple grammatical forms.

I would build a combination of:

1. Text normalization.
2. Language-specific number parsing.
3. Date and time extraction.
4. Hotel-specific vocabulary.
5. Booking field extraction.
6. Confidence evaluation.
7. Context-aware validation.

## **7.1 Polish examples**

| Spoken sentence                                                  | Extracted information                                    |
| ---------------------------------------------------------------- | -------------------------------------------------------- |
| Chciałbym zarezerwować pokój od dwunastego do piętnastego lipca. | Arrival: 12 July, departure: 15 July                     |
| Potrzebujemy pokoju dla dwóch dorosłych osób.                    | Adults: 2                                                |
| Będziemy z dzieckiem w wieku pięciu lat.                         | Children: 1, age: 5                                      |
| Na trzy noce.                                                    | Nights: 3                                                |
| Interesuje nas pokój dwuosobowy.                                 | Room type: double                                        |
| Przyjedziemy jutro.                                              | Arrival: tomorrow, subject to clarification of departure |

## **7.2 English examples**

| Spoken sentence                                                  | Extracted information                |
| ---------------------------------------------------------------- | ------------------------------------ |
| I would like to book a room from July twelfth to July fifteenth. | Arrival: July 12, departure: July 15 |
| We are two adults and one child.                                 | Adults: 2, children: 1               |
| We would like to stay for four nights.                           | Nights: 4                            |
| We need two double rooms.                                        | Rooms: 2, room type: double          |

## **7.3 Recommended parser architecture**

```
BookingTextParser
    |
    +-- LanguageDetector
    |
    +-- TextNormalizer
    |
    +-- NumberParser
    |     +-- PolishNumberParser
    |     +-- EnglishNumberParser
    |
    +-- DateParser
    |     +-- PolishDateParser
    |     +-- EnglishDateParser
    |
    +-- BookingEntityExtractor
    |     +-- GuestCountExtractor
    |     +-- RoomCountExtractor
    |     +-- RoomTypeExtractor
    |     +-- ContactExtractor
    |
    +-- SlotValidator
    |
    +-- BookingSessionUpdater
```

Important implementation details:

- Handle Polish inflections such as `dwóch`, `dwoje`, `dwie` and `dwoma`.
- Recognize spoken cardinal and ordinal numbers.
- Support absolute dates and relative expressions.
- Resolve missing years using the current hotel-local date.
- Distinguish arrival and departure dates.
- Detect contradictory information.
- Validate that departure occurs after arrival.
- Ask for clarification when the parsed result is uncertain.

I would use Kotlin's `java.time` API for date calculations.

**Most importantly, use separate confidence scores for STT and booking-field extraction.** A highly confident transcription does not necessarily mean that an ambiguous date has been interpreted correctly.

Every booking should have an explicit verbal confirmation before it is finalized.

# **8. SQLite database design**

The booking database should be local to the device.

I recommend Android Room rather than implementing raw SQLite access manually.

Room provides a structured data-access layer, migrations and transaction support.

## **8.1 Database schema**

Suggested tables:

| Table            | Responsibility                        |
| ---------------- | ------------------------------------- |
| `bookings`       | Main reservation records              |
| `booking_guests` | Guest information                     |
| `call_sessions`  | Call metadata and processing status   |
| `transcripts`    | Optional recognized conversation text |
| `hotel_settings` | Hotel configuration                   |
| `room_types`     | Configured room categories            |
| `room_inventory` | Available rooms and inventory         |
| `booking_events` | Confirmation and modification history |
| `tts_settings`   | Selected voice engine                 |
| `model_registry` | Installed speech models               |

Example booking record:

```
@Entity(tableName = "bookings")
data class BookingEntity(

    @PrimaryKey
    val id: String,

    val callId: String?,

    val guestName: String,

    val phoneNumber: String?,

    val checkIn: LocalDate,

    val checkOut: LocalDate,

    val adults: Int,

    val children: Int,

    val roomCount: Int,

    val roomType: String?,

    val status: BookingStatus,

    val language: String,

    val createdAt: Long

)
```

Recommended booking statuses:

- `DRAFT`
- `PENDING_REVIEW`
- `PENDING_CONFIRMATION`
- `CONFIRMED`
- `CANCELLED`
- `FAILED`

## **8.2 Important booking consideration**

There is an important distinction between collecting a reservation request and confirming an actual hotel reservation.

A standalone SQLite database can manage reservations reliably for a single device, provided it is the authoritative source of room inventory.

However, if the hotel also accepts reservations through Booking.com, reception staff, or another PMS, the application cannot independently guarantee availability without synchronizing those bookings.

For the first version, I recommend:

- Configurable room inventory.
- Transactional availability checks.
- Preventing duplicate bookings.
- Booking reference generation.
- Pending-review status when availability cannot be verified.
- Manual confirmation through the admin panel.

This prevents the AI from promising a room that does not actually exist.

## **8.3 Database administration features**

The admin panel should support:

- Booking search.
- Booking editing.
- Booking cancellation.
- Filtering by date and status.
- Call history.
- Booking export to CSV.
- Database backup.
- Database restoration.
- Database migrations.

Do not store raw call recordings by default. Keep transcripts only when required, with configurable retention and appropriate privacy controls.

# **9. Android administration panel**

Required functionality

I recommend developing the administration panel directly within the Android application using Jetpack Compose.

There is no need to create another web application.

The administration panel should be available to hotel employees independently of active telephone calls.

## **9.1 Proposed screens**

[Staytus | Hotelier Guest Experience Platform](https://images.openai.com/static-rsc-4/tRYB0Jio-xxHZzH3vwSL1cn0ZmBhhf9QMJ_W9dwkCupjpU0YixfSvB84LgBwS8H2otSAx7CpP0_p93ljx9xgztcZnLt77iDP6qH7B-EcpandO5XRVKU_A7hBVDbehljZNCj_NImso2xXXhG0OfhZYI-zcISgl2tpw1AxCOT6cHI?purpose=inline)

**1. Dashboard**

Overview of today's bookings, recent calls, active sessions, application status and model readiness.

[У Контур.Отеля появилось мобильное приложение — Контур.Отель](https://images.openai.com/static-rsc-4/ojIFRlZKu2kBp22uvhDHoMgiIacBbEFlRqfOflXfbEKPG2rsyFX58UlAZznR_0_AYJBr5HLSlRMJb7lSt0x6RXKJxAr5rPY8xSi_g8XrrV1sJZHx3JH7OL8PbcXddOfidZYsKr3kWCrdY7eIF5SCXBN5XOVK7P90AHv3u0eu3Bc?purpose=inline)

**2. Booking management**

Reservation list, guest details, dates, room types, confirmation status, editing and cancellation.

[Settings Screen (toggles, preferences) by Amusan Titilope on Dribbble](https://images.openai.com/static-rsc-4/Usv9QZLBtn36ExW9MNKuopcG2CjnLfyppviAoveO_aY_g7VLjGTr7HZs3BWAlZze61BGNwn7aT9tOyDJEzhl8yG24lgsKjoQ-t9GwSGPmP_qaiOM_McTNheE12THNIP_FElFW8UUereVTXZ1HzDz75sY2Z9I88QeIvgHld1YlCI?purpose=inline)

**3. Hotel configuration**

Hotel name, opening information, room inventory, room types, prices, check-in/out times and policies.

[Carer Mobile App — CareVaultc | CareVault](https://images.openai.com/static-rsc-4/dQf6ZowTV299Pd_3stu3DP9QnpaaqMjGq2YHIj7JG7TNSB7CdCrjXnatJKwv4dnhRmyDxVLTqsm7aMBTYsbA22DNAydepgYu9eL06tPtvhWFVtp8wNMqGwgmGUd6Ah10eUt7RcLxaE_rRZ4Yjo8857il-FUWTElAD427mXwGJjc?purpose=inline)

**4. Language and conversation settings**

Polish and English scenarios, language defaults, greetings, prompt templates and supported booking flows.

[sherpa-onnx:基于 ONNX 的语音处理工具项目 - AtomGit](https://images.openai.com/static-rsc-4/Z7TNrQ8CdQkces7oTQDjTpYz9GUE71MdCjohILnTlnmrA4_UawE1Ky_Tb959yraDISngAfSlCJH-ncB3pngkYrL4bUiDjcsW1r5D4tl8g7hF8kE6hkn5Nc6vxmohOqXP6EDu02teCRSx0BKXiufXsj6GssRipmIebt2cvWw9G5U?purpose=inline)

**5. AI model configuration**

STT model selection, installed model size, model download, model status, device memory and processing diagnostics.

[Asistente Virtual AI | Altostratus](https://images.openai.com/static-rsc-4/8_EqcZQUWAp_Lm1NbvWQsfAy9WPIhKXJULJifHUliVpA7hbQEFbogI8usgG5BE2faoPsp01J8p2mCI7__tQcXE-hye03H9NGsY2LH-6XfsFr4jM0ktnGq-P118thKN4GBfPHsk4v58XA2-Qtc_F2wAhJUBYspOZToMa54nTPacE?purpose=inline)

**6. Voice configuration**

Prerecorded audio, local TTS, external LAN TTS, voice selection, endpoint configuration, testing and fallback settings.

## **9.2 Suggested administration settings**

| Setting                | Description                             |
| ---------------------- | --------------------------------------- |
| Hotel name             | Name used in greetings                  |
| Default language       | Polish or English                       |
| Language detection     | Automatic or manual                     |
| STT engine             | Vosk / Whisper / other supported engine |
| STT model              | Model selected per language             |
| TTS engine             | Recorded / Android / Local / LAN        |
| LAN TTS URL            | External synthesis endpoint             |
| Audio response timeout | Maximum allowed waiting time            |
| Check-in time          | Configurable hotel policy               |
| Check-out time         | Configurable hotel policy               |
| Minimum stay           | Minimum number of nights                |
| Room inventory         | Available room count                    |
| Booking confirmation   | Automatic or manual                     |
| Conversation timeout   | Maximum idle time                       |
| Transcript retention   | Retention period                        |
| Admin security         | PIN or biometric protection             |

The administration screen should also have an explicit **Test Voice Agent** function, allowing reception staff to simulate conversations without placing a real phone call.

# **10. Recommended Android project structure**

I would refactor the existing project progressively instead of replacing the entire repository.

The target structure could look like this:

```
hotel-voice-agent/
│
├── android/
│   │
│   ├── app/
│   │   └── src/main/
│   │       │
│   │       ├── telecom/
│   │       │   ├── InCallService.kt
│   │       │   ├── CallController.kt
│   │       │   └── CallStateManager.kt
│   │       │
│   │       ├── shell/
│   │       │   ├── AdbPairingManager.kt
│   │       │   ├── ShellHelperLauncher.kt
│   │       │   └── ShellAudioBridge.kt
│   │       │
│   │       ├── audio/
│   │       │   ├── AudioInput.kt
│   │       │   ├── AudioOutput.kt
│   │       │   ├── AudioFrameBus.kt
│   │       │   ├── VoiceActivityDetector.kt
│   │       │   └── AudioSessionManager.kt
│   │       │
│   │       ├── speech/
│   │       │   ├── SttEngine.kt
│   │       │   ├── VoskSttEngine.kt
│   │       │   ├── WhisperSttEngine.kt
│   │       │   └── SpeechModelManager.kt
│   │       │
│   │       ├── parser/
│   │       │   ├── BookingTextParser.kt
│   │       │   ├── PolishDateParser.kt
│   │       │   ├── EnglishDateParser.kt
│   │       │   ├── PolishNumberParser.kt
│   │       │   ├── EnglishNumberParser.kt
│   │       │   └── BookingSlotValidator.kt
│   │       │
│   │       ├── conversation/
│   │       │   ├── BookingAgent.kt
│   │       │   ├── BookingStateMachine.kt
│   │       │   ├── BookingSession.kt
│   │       │   └── ConversationPrompts.kt
│   │       │
│   │       ├── booking/
│   │       │   ├── BookingService.kt
│   │       │   ├── AvailabilityService.kt
│   │       │   └── BookingValidator.kt
│   │       │
│   │       ├── tts/
│   │       │   ├── TtsEngine.kt
│   │       │   ├── RecordedAudioEngine.kt
│   │       │   ├── AndroidTtsEngine.kt
│   │       │   ├── SherpaTtsEngine.kt
│   │       │   └── LanTtsEngine.kt
│   │       │
│   │       ├── database/
│   │       │   ├── HotelDatabase.kt
│   │       │   ├── BookingDao.kt
│   │       │   ├── CallSessionDao.kt
│   │       │   ├── HotelSettingsDao.kt
│   │       │   └── entities/
│   │       │
│   │       ├── admin/
│   │       │   ├── DashboardScreen.kt
│   │       │   ├── BookingScreen.kt
│   │       │   ├── HotelSettingsScreen.kt
│   │       │   ├── ModelSettingsScreen.kt
│   │       │   └── TtsSettingsScreen.kt
│   │       │
│   │       ├── config/
│   │       │   ├── AppPreferences.kt
│   │       │   └── HotelConfiguration.kt
│   │       │
│   │       └── service/
│   │           └── VoiceAgentService.kt
│   │
│   ├── protocol/
│   │
│   └── build.gradle.kts
│
├── tests/
│   ├── parser/
│   ├── booking/
│   ├── conversation/
│   ├── speech/
│   └── integration/
│
├── models/
│   ├── stt/
│   └── tts/
│
├── audio/
│   ├── pl/
│   └── en/
│
└── docs/
    ├── ARCHITECTURE.md
    ├── BOOKING_WORKFLOW.md
    ├── AUDIO_PIPELINE.md
    ├── MODEL_CONFIGURATION.md
    └── DEPLOYMENT.md
```

The `transport/` package should disappear from the production architecture. The `protocol/` module can be reduced or removed if it only exists for communication with the remote server.

The shell helper and call-audio bridge should remain independent of the STT, TTS and booking implementations.

This separation is important because it allows the application to change its speech recognition engine without changing how it answers telephone calls.

# **11. Implementation roadmap**

I recommend eight development phases.

## **Phase 0 — Technical feasibility and existing application audit**

Status: implemented in code; real-device verification pending. See the progress log above.

Highest priority

Before modifying the complete application, establish that the current call audio functionality can be used directly by an on-device agent.

Tasks:

1. Inspect existing Telecom and Shell modules.
2. Identify the exact audio bridge interfaces.
3. Identify where audio is currently sent to the server.
4. Replace remote audio streaming with a local audio consumer.
5. Test sending locally generated audio back into an active call.
6. Validate operation after screen lock and application backgrounding.
7. Test Wireless debugging pairing and helper recovery.

**Deliverable:** A basic Android application that answers a telephone call, captures speech audio locally and plays a locally generated response.

Exit criterion: a complete two-way voice test without the OpenLine server.

This is the first major technical milestone.

## **Phase 1 — Remove server dependencies**

Status: implemented in code; see the progress log above.

Tasks:

- Remove remote API client.
- Remove WebSocket transport.
- Remove QR server pairing.
- Remove API key configuration.
- Replace remote event handling with internal Kotlin events.
- Introduce a local call-session manager.
- Keep the existing telephony and shell helper implementation.

Introduce an internal event architecture:

```
sealed interface VoiceAgentEvent {

    data object CallStarted : VoiceAgentEvent

    data class AudioReceived(
        val pcm: ShortArray
    ) : VoiceAgentEvent

    data class TranscriptReceived(
        val text: String
    ) : VoiceAgentEvent

    data class ResponseGenerated(
        val text: String
    ) : VoiceAgentEvent

    data object CallEnded : VoiceAgentEvent

}
```

**Deliverable:** Standalone Android call-handling application with no dependency on the remote server.

## **Phase 2 — Implement offline speech recognition**

Status: implemented in code; model download and real-device benchmarks pending. See the progress log above.

Tasks:

- Integrate STT runtime.
- Implement VAD and endpoint detection.
- Add Polish model.
- Add English model.
- Implement model download and initialization.
- Implement model switching.
- Add partial and final transcription.
- Add STT confidence reporting.
- Display live transcription in the admin/debug interface.

Test the models on actual GSM call audio.

**Deliverable:** Working Polish and English transcription on the Android device.

## **Phase 3 — Booking parser and conversational engine**

Status: implemented in code; see the progress log above. Device/build verification pending.

Tasks:

- Implement multilingual text normalization.
- Implement Polish date and number parsers.
- Implement English date and number parsers.
- Implement booking slot extraction.
- Implement booking state machine.
- Add missing-information detection.
- Add confirmation and readback.
- Add error recovery.
- Add human takeover or a safe fallback when the agent cannot continue.

**Deliverable:** Complete voice-controlled booking conversation without an LLM.

## **Phase 4 — Speech synthesis**

Tasks:

- Implement recorded audio player.
- Record Polish conversation templates.
- Record English conversation templates.
- Implement dynamic speech output.
- Add optional Android TTS.
- Add optional Piper/Sherpa-ONNX.
- Implement LAN TTS adapter.
- Add timeouts and fallback handling.
- Implement interruption and barge-in.

**Deliverable:** Full spoken interaction with configurable speech output.

## **Phase 5 — SQLite and booking persistence**

Tasks:

- Implement Room database.
- Implement booking entities.
- Implement call-session persistence.
- Implement booking transactions.
- Implement room inventory checks.
- Implement unique booking references.
- Implement status transitions.
- Add database migration support.
- Add CSV export and backup.

**Deliverable:** Every accepted booking is persisted locally and available through administration.

## **Phase 6 — Admin panel**

Tasks:

- Implement dashboard.
- Implement hotel profile settings.
- Implement room inventory.
- Implement booking management.
- Implement language configuration.
- Implement conversation settings.
- Implement STT selection.
- Implement TTS configuration.
- Implement local model management.
- Implement diagnostics and log viewing.
- Implement PIN/biometric protection.

**Deliverable:** Hotel staff can configure and operate the entire application without editing code or configuration files.

## **Phase 7 — Production hardening**

Tasks:

- Handle Android process termination.
- Handle helper-process failure.
- Implement call recovery.
- Test network loss.
- Test local TTS unavailability.
- Test database corruption recovery.
- Test low-memory situations.
- Optimize inference latency.
- Implement secure backup and restoration.
- Perform device compatibility testing.
- Prepare release APK/AAB.
- Prepare installation and configuration documentation.

**Deliverable:** Production-ready application suitable for deployment on the reception Android device.

# **12. Production requirements and acceptance criteria**

This phase should not be skipped. A working voice demonstration is not equivalent to a reliable telephone receptionist.

I recommend the following acceptance criteria.

| Area              | Acceptance criterion                                                       |
| ----------------- | -------------------------------------------------------------------------- |
| Telephony         | Reliably handle incoming calls on supported devices                        |
| Audio             | Two-way audio without feedback or significant distortion                   |
| Offline operation | STT, booking logic and local persistence work without internet             |
| Language          | Polish and English booking flows work independently                        |
| STT performance   | Real-time factor below 1.0 on the minimum supported device                 |
| Speech latency    | Target less than 1.5 seconds from end of utterance to first response audio |
| Parser            | Correctly resolve tested dates, numbers and guest counts                   |
| Confirmation      | Never confirm an unvalidated booking                                       |
| SQLite            | No lost or duplicated bookings during repeated call events                 |
| TTS               | External TTS failure causes automatic local fallback                       |
| Admin             | Configuration changes take effect without rebuilding the APK               |
| Recovery          | Recover safely from helper-process failures                                |
| Stability         | Complete extended call tests without application crashes                   |

These are proposed engineering targets, not measured results from your current application.

### **Device compatibility**

This is particularly important for your project.

The existing README documents Android 10+ for application installation but Android 11+ for call-audio functionality. For the production voice-agent feature, I would establish Android 11 (API 30) as the initial minimum supported version, subject to testing the actual helper implementation.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://raw.githubusercontent.com\&sz=32)

GitHub



You should test at least:

- Android 11.
- Android 12/13.
- Android 14.
- Android 15 and newer supported releases.
- At least two different smartphone manufacturers.

Android's default dialer role and foreground-service requirements also need to be respected. In particular, an application acting as the default phone application must implement the required dialer interfaces and incoming/ongoing call UI. Newer Android versions impose additional foreground-service requirements.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

Android Developers+1



# **13. Recommended MVP scope**

To avoid spending months developing unnecessary functionality, I would divide the project into two releases.

## **MVP — First production candidate**

Priority 1

**Required functionality**

- Standalone Android application.
- Incoming SIM telephone calls.
- Existing local shell audio bridge.
- Offline Vosk Polish and English models.
- Live transcription.
- Polish and English booking scenarios.
- Date and number parser.
- Deterministic booking state machine.
- Recorded speech responses.
- Optional Android TTS for variable information.
- SQLite/Room database.
- Basic booking administration.
- Hotel and language configuration.
- Offline operation.

  **Explicitly excluded from MVP**
- LLM.
- Cloud STT.
- Mandatory neural TTS.
- Remote application backend.
- Multi-hotel management.
- Multi-device synchronization.
- Advanced PMS integration.

## **Version 2 — Enhanced receptionist**

Priority 2

- Whisper multilingual alternative.
- Piper/Sherpa-ONNX local TTS.
- LAN TTS integration.
- Advanced Polish and English conversation scenarios.
- More flexible booking modifications.
- Cancellation handling.
- Reservation availability rules.
- Extended reporting and analytics.
- Enhanced diagnostics.
- PMS integration or booking synchronization, if required.

This approach keeps the first release small and substantially reduces the complexity of debugging the audio pipeline.

# **14. Final architectural decisions**

These are the decisions I would make before starting implementation.

| Decision             | My recommendation                                           |
| -------------------- | ----------------------------------------------------------- |
| Backend              | Remove completely from normal operation                     |
| Telephony            | Preserve existing OpenLine Android telephony implementation |
| Audio capture        | Preserve shell helper initially                             |
| STT                  | Vosk initially, Whisper as alternative                      |
| Language handling    | Explicit PL/EN selection initially                          |
| LLM                  | Do not use in MVP                                           |
| Booking intelligence | Deterministic state machine                                 |
| Text parsing         | Custom Polish and English parsers                           |
| Database             | SQLite + Room                                               |
| Default TTS          | Prerecorded audio                                           |
| Dynamic TTS          | Optional local/system engine                                |
| External TTS         | Pluggable LAN adapter                                       |
| Configuration        | Jetpack Compose admin panel                                 |
| Storage              | Local device                                                |
| Deployment           | Standalone APK                                              |

# **15. Three architectural risks to resolve early**

**1. Cellular call audio is the biggest technical risk.**

The project already has a working approach, but the helper relies on elevated shell permissions and Wireless debugging. Any device restrictions or changes in Android/OEM behaviour can affect call audio. Make this a mandatory feasibility gate rather than assuming the current implementation is portable to every Android device.

**2. A local booking database is not automatically a hotel-wide inventory system.**

A standalone device can maintain bookings, but it cannot know about reservations accepted elsewhere unless inventory is synchronized. Define whether the system creates confirmed reservations or booking requests requiring reception approval.

**3. STT accuracy matters more than conversational sophistication.**

A mistake in a greeting is harmless. A mistake in an arrival date, departure date or number of guests can create an expensive operational problem. Prioritize the speech-recognition benchmark and booking-field parser over implementing more conversational features.

# **My final recommendation**

I would build this as a **small, deterministic, fully offline Android receptionist**, rather than another general-purpose AI voice agent.

The initial technology combination would be:

# **Recommended MVP stack**

[Online Android emulator: what to choose? - Mobi.gg](https://images.openai.com/static-rsc-4/BSE_mBbPmQASXOlrT0HoloqulqqX5IrgCgpSpINaVMbE1JuIOlxOLs_6XySw8KaUcflgpksHR6Q7vvsNMlBNbzRCey6AmLCmPkn6RgbhgTCCi4ujTOJGfZ2xdvqjAT5L4pEGcz4teKnlCjm6r5qUpc1MByaBGIEoHIH0TvND7MQ?purpose=inline)

**Android Kotlin + Jetpack Compose**

Application, interface and admin panel

[Benchmarking Top Open-Source Speech Recognition Models (2025)](https://images.openai.com/static-rsc-4/lqEHkvc_-zOMdtKx_O19be2hgxfOaGSfj1Tbg0nZjFlrPXB_HBIzDRTGQ9iramJfL8Jg-YbfG8kVBbAPdUcsFa0wAZmkJI-mFU8yXA2jLdEe5K2n9j4YgoG6y4TYeH77jwkQMJBhQDu3ORcnJGkYxTqcfiss8LttZ-CSf127VLc?purpose=inline)

**Vosk STT**

Lightweight Polish and English transcription

**Silero VAD + Kotlin booking parser**

Speech detection, date extraction and number interpretation

**Deterministic Booking Engine**

No cloud LLM or expensive inference

**Room + SQLite**

Local booking persistence and hotel inventory

**Prerecorded Audio + Optional TTS**

Local speech and replaceable LAN TTS adapter

The most important implementation principle is to separate the five independent responsibilities:

1. Telephone call handling.
2. Speech recognition.
3. Booking conversation and text parsing.
4. Database and reservation management.
5. Speech synthesis.

That will make the application easier to maintain and allow you to replace individual speech models without rebuilding the entire hotel agent.

**My suggested first development milestone is a server-free Android prototype that answers an actual SIM call, transcribes the caller locally in Polish or English, generates a response from a prerecorded audio file, and saves a test booking in SQLite.** Once that works reliably, the remaining features can be developed independently.
