# Production hardening (Phase 7)

Phase 7 makes the offline Android agent survive a bad network, a dead helper process, missing speech
assets, a corrupt database and low memory. No deployment, packaging or publishing work is included.

## Local-only network contract

There is no backend. The only sockets are on `127.0.0.1`:

- `47811` — shell helper control channel (JSON lines, shared token, app version check).
- `47812` — app-process PCM endpoint (16 kHz mono PCM16, 20 ms frames, shared token).

A wireless-ADB connection is used once to start the shell-UID helper. After the first successful
start the helper enables adbd TCP mode on port `5555`, which stays reachable over loopback until the
next reboot even if Wi-Fi drops. `FailurePolicy.canStartWithoutWifi(...)` documents the two ways a
restart can succeed: loopback adbd is already listening, or Wi-Fi is available for wireless debugging.

**Checklist — network loss**

- [ ] Start the app on Wi-Fi and complete one full call.
- [ ] Turn off Wi-Fi mid-call; the active call keeps flowing through loopback.
- [ ] Switch to mobile data and force-stop/restart the app; the helper restarts without re-pairing.
- [ ] Reboot the phone with Wi-Fi off; startup reports that Wi-Fi is required until adbd TCP mode is
      restored (expected limitation, not a crash).
- [ ] Confirm no HTTP request leaves the device unless the optional LAN TTS provider is explicitly
      selected in the admin panel.

## Shell helper watchdog

`CallAudioBridge` pings the helper every 15 seconds during a call. A failed ping or a PCM channel
disconnect emits `AudioChannelDisconnected` and starts a bounded recovery sequence:

1. Stop the local PCM channel and ask the stale helper to exit.
2. `FailurePolicy.helperRestart(failures)` waits 250/500/750 ms and calls `ShellLauncher.ensureRunning`.
3. On success, restart `LocalPcmChannel` and re-issue `start` for the same call.
4. Stop after three failed restarts, or immediately on `PairingRequired` / `NeedsWifi`.

Every step is written to `DiagnosticsLog` under the `audio` tag. The loop never retries forever and
never re-pairs automatically with a new host.

**Checklist — helper failure**

- [ ] During a call, `kill <shell pid>` from a local shell; audio resumes within a few seconds.
- [ ] Repeat three times in a row; the diagnostics log shows a bounded stop after the limit.
- [ ] Remove pairing data and start a call; status is `SETUP_REQUIRED` and the app does not crash.
- [ ] Re-pair using the system **Pair device with pairing code** dialog; the next call succeeds.

## TTS fallback and warm-up

`TtsEngineFactory` always builds the local recorded + Android engines before the optional `lan`,
`sherpa` or `silent` provider. If a provider fails to initialise, synthesises too slowly
(`synthesisTimeoutMs`) or returns no audio, `TtsOutputRouter` records the reason and continues to the
next engine. Fixed prompts are pre-rendered by `warmUp()` at startup and cached across calls;
`trimMemory(CLEAR_CACHES)` drops the cache without changing the configured provider chain.

**Checklist — local TTS unavailable**

- [ ] Select the `lan` provider with an unreachable URL; the caller hears the local fallback.
- [ ] Delete all WAV recordings; the Android/system engine still speaks dynamic readbacks.
- [ ] Select `silent`; no audio is injected, but the dialogue and persistence still complete.
- [ ] Confirm the diagnostics status reports the last TTS error instead of a crash.

## Call recovery after process death

`CallRecoveryStore` saves a `VCALL1` snapshot (call id, number, direction, start time, dialogue
session, committed reference) in app-private storage. `VoiceAgentInCallService` compares it with the
Telecom call id on rebind, restores the session and emits `CallRecovered`. Audio is re-routed without
resetting the dialogue, the caller is not greeted again, and the persistence coordinator consults
`hasCommittedCall(callId)` before any new commit. A corrupt snapshot is ignored.

**Checklist — call recovery**

- [ ] Start a call, reach the confirmation step, then force-stop the app from Settings.
- [ ] Reopen/answer the same call; the agent resumes from the confirmation prompt.
- [ ] Confirm verbally; exactly one `VA-...` booking exists in the admin panel.
- [ ] Force-stop again after confirmation and reconnect; no duplicate booking is created.

## Database corruption

`BookingDatabase.openSafely(context)` verifies readability off the main thread at startup. Only a
genuine SQLite file-damage error (malformed, not a database, corrupt, disk image) triggers recovery;
any other error is rethrown without renaming files, so a healthy database is never discarded. On
genuine corruption it closes the handle, renames the main database and its `-wal`, `-shm` and
`-journal` files to `*.corrupt-<millis>`, rebuilds a fresh seeded database and logs the quarantine
names.

**Checklist — database corruption**

- [ ] With the app stopped, replace `voice_agent.db` with an invalid file in a test device copy.
- [ ] Start the app; it boots, seeds default inventory and logs the quarantine event.
- [ ] Confirm the `*.corrupt-*` files remain app-private and are never uploaded.
- [ ] Restore a known-good `VBACKUP2` from the admin dashboard and verify the counters refresh.

## Low memory

`FailurePolicy.memoryAction(level)` maps `ComponentCallbacks2` levels to three actions:

| Level | Action |
| --- | --- |
| below 10 (`TRIM_MEMORY_RUNNING_LOW`-ish and UI visible) | none |
| 10–14, 16–79 (`UI_HIDDEN`, `BACKGROUND`, `MODERATE`) | clear TTS cache / STT partial text |
| 15 (`RUNNING_CRITICAL`) or 80+ (`COMPLETE`) | release Vosk model and TTS engines, drop the TTS cache, clear the log |

`VoiceAgentApplication.onLowMemory()` delegates to the same path. Engines are recreated lazily on the
next call or by `warmUp()`.

**Checklist — low memory**

- [ ] Enable Android's "Don't keep activities" and background the app during a call.
- [ ] Exercise the admin **Models** screen with several other apps open; no OOM or ANR.
- [ ] Confirm the diagnostics log records each `trim level ... -> ...` transition.
- [ ] Return to the foreground and verify the next prompt re-initialises the required engine.

## Device compatibility

These checks require real Android hardware and a live call path, so they remain manual verification
tasks before real deployment; they are not claimed as completed here. The local Android SDK, Gradle
and JDK toolchain is installed and debug compilation is verified.

- [ ] Default dialer role can be granted on Android 12–15.
- [ ] `enterBackgroundAudioProcessing()` is accepted on supported builds and the fallback audio
      path works where it is refused.
- [ ] Wireless ADB pairing and `WRITE_SECURE_SETTINGS` grant behave consistently across vendors.
- [ ] Vosk PL/EN models load on devices with at least 2 GB RAM.
- [ ] Biometric unlock degrades to PIN when no strong sensor is present.
- [ ] Two-way audio is intelligible with the speaker, headset and Bluetooth SCO routes.

## Verification status

Pure-JVM tests in `Phase7HardeningTest.kt` cover the retry/network policy, memory policy, `VCALL1`
codec, `VBACKUP2` encryption and fallback, database quarantine planning and TTS cache behaviour.
Room KSP compilation and Compose compilation are verified locally by `:app:assembleDebug`; the device
checklists above still require Android hardware and manual validation.
