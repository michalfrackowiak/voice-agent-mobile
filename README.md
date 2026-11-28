# voice-agent-mobile

An **offline-first Android hotel voice agent**. Incoming calls are answered on-device: speech is
recognized locally, a deterministic (no-LLM) dialogue collects booking details, the caller gives
explicit verbal confirmation, and the booking is stored locally. There is no backend, cloud LLM,
cloud STT, or required external service.

> Status: prototype / hardening build (`0.1.0`, version code 1). The debug APK is unsigned and no
> release artifact has been published. Several checks still require real hardware — see
> [Verification status](#verification-status).

## Features

- **On-device speech recognition** — Vosk 0.3.75 with energy-based VAD; Polish and English models
  are installed on-device through the admin panel (models are not bundled with the APK).
- **Deterministic dialogue** — a state machine with PL/EN prompts, slot extraction with confidence,
  validation, corrections, barge-in handling, retry limits and human fallback. Bookings are only
  committed after an explicit spoken confirmation readback.
- **Flexible speech output** — prerecorded WAV prompts, offline Android TTS, an optional LAN TTS
  endpoint, a Sherpa/Piper seam and a silent provider, with provider fallback, caching and
  generation-token guards against stale speech.
- **Local persistence** — Room 2.6.1 with exported schemas, room inventory with atomic capacity
  reservation, unique `VA-<yyyyMMdd>-<8HEX>` booking references, status transitions, call history,
  `VCALL1` process-recovery snapshots and local CSV export.
- **Secure backup** — `VBACKUP2` passphrase-protected AES-GCM export/restore (PBKDF2-HMAC-SHA256),
  with legacy `VBACKUP1` restore available only through an explicit legacy path.
- **Admin console** — Jetpack Compose / Material 3 UI with dashboard, hotel profile, inventory
  editing, booking/call review, TTS/STT configuration, diagnostics and local PIN/biometric gating.
  Settings apply to the running agent without a restart.
- **Telecom integration** — an in-call activity and call-audio bridge that route call audio through
  an authenticated loopback PCM channel, including a bounded shell-helper watchdog.

## Requirements

- JDK 21 (Gradle JVM).
- Android SDK platform `android-36.1` (release 36, minor API level 1), build-tools `36.1.0`.
- Android minSdk 30, targetSdk 35.
- Gradle 8.13 via the included wrapper; Android Gradle Plugin 8.13.2, Kotlin 2.0.21, KSP
  `2.0.21-1.0.28`.
- A `android/local.properties` pointing at the Android SDK (machine-local, not committed).

## Build and verify

Run all commands from the `android/` directory:

```powershell
.\gradlew.bat :app:assembleDebug                                   # build the debug APK
.\gradlew.bat :app:lintDebug                                        # static analysis
.\gradlew.bat :app:testDebugUnitTest                                # JVM unit tests
.\gradlew.bat :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat :app:check                                            # debug + release checks
```

On macOS/Linux use `./gradlew` with the same arguments. The debug APK is written to
`android/app/build/outputs/apk/debug/app-debug.apk`. Build outputs and `local.properties` are
gitignored.

Current verification baseline: `:app:lintDebug` reports 0 errors, `:app:testDebugUnitTest` passes
382/382 tests across 34 suites, and `:app:assembleDebug` succeeds.

## On-device setup

1. Install the APK on a device with a SIM/telecom call path. Grant the requested call, audio and
   notification permissions.
2. Open the admin panel and install the Polish and/or English Vosk models. TTS prompts can use
   on-device recordings, offline Android voices, or an optional LAN TTS endpoint; see
   [docs/tts-recordings.md](docs/tts-recordings.md).
3. For live call audio, bootstrap the shell helper using the app's wireless-ADB pairing flow. This
   requires a real device and manual pairing; it is not exercised by JVM tests.
4. Configure room inventory and the hotel profile in the admin panel before taking calls.

## Repository layout

- `android/app/src/main/kotlin/com/voiceagent/mobile/` — application, `admin/`, `audio/`,
  `config/`, `conversation/`, `diagnostics/`, `parser/`, `persistence/`, `recovery/`, `shell/`,
  `speech/`, `telecom/` and `tts/` packages.
- `android/app/src/test/kotlin/com/voiceagent/mobile/` — plain JVM JUnit regressions.
- `docs/` — [admin panel](docs/admin-panel.md), [persistence and backup](docs/persistence.md),
  [TTS recordings](docs/tts-recordings.md) and
  [production hardening checklists](docs/production-hardening.md).
- `roadmap.md` — authoritative, verified progress log for the port and subsequent hardening steps.

## Verification status

Automated JVM verification (lint, unit tests, debug build, release checks) passes. The following
remain **manual, hardware-blocked** checklist items and are not claimed as verified here:
real-device compatibility and two-way call audio, Vosk accuracy on live speech, low-memory behavior,
process-recovery on a real device, and audibility of manual tones. See
[docs/production-hardening.md](docs/production-hardening.md) for the full checklists.

All data stays on-device; no deployment, installation or publishing is performed by the build.
