# voice-agent-mobile

An **offline-first Android hotel voice agent**. Incoming calls are answered on-device: speech is
recognized locally, a deterministic (no-LLM) dialogue in Polish or English collects booking details,
the caller gives explicit verbal confirmation, and the booking is stored locally. It is a Kotlin
Android application with a local staff dashboard — not a hosted service — with no required backend,
cloud LLM, cloud STT, or external service.

> Status: prototype / hardening build (`0.1.0`, version code 1). The debug APK is unsigned and no
> release artifact has been published. Several checks still require real hardware — see
> [Verification status](#verification-status).

## What it does

- Integrates with Android Telecom as the default phone app and routes call audio to the on-device
  agent through an authenticated loopback PCM channel, with a bounded shell-helper watchdog.
- Uses offline Vosk 0.3.75 speech recognition with energy-based VAD after the selected Polish or
  English model has been installed on the device.
- Runs a deterministic booking state machine that collects guest, date, room and contact details with
  per-field confidence, validates and corrects them, supports barge-in and retry limits, falls back
  to a human, and asks the caller to confirm before saving.
- Speaks fixed prompts from optional WAV recordings and supports offline Android TTS, an optional
  administrator-configured LAN TTS endpoint, a Sherpa/Piper extension point, and silent output.
  Configured fallbacks, caching and generation guards handle unavailable engines and stale speech.
- Stores calls, confirmed bookings, room inventory and booking status history in a local Room
  database. Staff can review bookings, manage inventory, export CSV, and create or restore backups
  from the admin panel.
- Protects backups with `VBACKUP2` (passphrase-derived AES-GCM via PBKDF2-HMAC-SHA256) and supports
  `VBACKUP1` restore only through an explicit legacy path. Active calls use `VCALL1` snapshots for
  process-recovery.
- Includes local diagnostics and recovery for interrupted calls, helper-process failures and
  database corruption. Settings apply to the running agent without a restart.

Speech models are downloaded on demand and are not bundled in the APK. Call audio, bookings, settings
and backups are handled locally; the optional LAN TTS provider sends synthesis requests only to the
configured endpoint.

## How it works

```mermaid
flowchart LR
    Caller([Phone caller]) -->|cellular call| Telecom[Android Telecom / InCallService]
    Telecom --> Bridge[Local call-audio bridge\nloopback PCM + shell helper]
    Bridge --> STT[Offline STT\nVosk PL/EN + VAD]
    STT --> Agent[Deterministic booking agent\nstate machine + parsers]
    Agent --> TTS[TTS router\nrecorded / Android / LAN / silent]
    TTS --> Bridge
    Agent -->|explicit verbal confirmation| DB[(Room DB\nbookings, inventory, history)]
    DB --> Admin[Local admin panel\nreview, export, backup/restore]
    Admin -. settings apply live .-> Agent
```

> The diagram shows the on-device flow. Only model download and optional LAN TTS use the network;
> call audio, transcripts, bookings, and backups stay local.

## Requirements

- JDK 21 for the Gradle JVM (Kotlin/Java bytecode target is 17); Gradle 8.13 via the included
  wrapper, Android Gradle Plugin 8.13.2, Kotlin 2.0.21, KSP `2.0.21-1.0.28`.
- Android Studio with SDK platform `android-36.1` (release 36, minor API level 1) and build-tools
  `36.1.0`. A machine-local `android/local.properties` points at the SDK and is not committed.
- Android 11 (API 30) or newer for installation; minSdk 30, targetSdk 35. Telephony hardware is
  optional for building.
- For real call-audio operation, a compatible phone that allows the app to become the default phone
  app and supports the setup flow shown in the app. Wireless debugging is used to launch the local
  call-audio helper.

## Build and test

Open the `android` directory in Android Studio, or run the Gradle wrapper from that directory:

```powershell
.\gradlew.bat :app:assembleDebug                                   # build the debug APK
.\gradlew.bat :app:lintDebug                                        # static analysis
.\gradlew.bat :app:testDebugUnitTest                                # JVM unit tests
.\gradlew.bat :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat :app:check                                            # debug + release checks
```

On macOS/Linux use `./gradlew` with the same arguments. The debug APK is written to
`android/app/build/outputs/apk/debug/app-debug.apk`. Build outputs and `local.properties` are
gitignored. The unit tests are plain JVM tests; device-dependent behavior — default-phone-app
selection, wireless debugging, call-audio routing and installed speech/TTS voices — must be verified
on a supported Android phone.

Current verification baseline: `:app:lintDebug` reports 0 errors, `:app:testDebugUnitTest` passes
408/408 tests across 35 suites, and `:app:assembleDebug` succeeds.

### Release signing

Release signing is optional and configured only through a machine-local `android/local.properties`
(see [the example](android/local.properties.example)). Four keys are read from that gitignored file:
`voiceagent.release.keystore` (path to your keystore),
`voiceagent.release.storePassword`, `voiceagent.release.keyAlias` and
`voiceagent.release.keyPassword`. Use forward slashes or doubled backslashes in Windows paths. When
all four are present, `.\gradlew.bat :app:assembleRelease` (or `./gradlew` on macOS/Linux) produces
a signed APK at `android/app/build/outputs/apk/release/app-release.apk`. A clean checkout has no
`local.properties`, so the release variant remains unsigned until you configure it locally. No key
material is committed to this repository. See [docs/release.md](docs/release.md) for the full
release process.

## First-run setup

For a step-by-step walkthrough of installation, calls, the admin panel and backups, see the
[user guide](docs/user-guide.md).

1. Install the debug APK and open the app. Grant the requested call, audio and notification
   permissions.
2. Follow the setup screen to set the app as the default phone app and configure Wireless debugging
   for the local audio helper.
3. Choose Polish or English and install the matching Vosk speech model. Model downloads require
   internet access; recognition runs on-device after installation.
4. Optionally add language-specific prompt recordings or select/configure another TTS provider. For
   exact recording locations and formats, see [TTS recordings](docs/tts-recordings.md).
5. In the admin panel, configure the hotel profile and room inventory before taking calls.

The setup screen also includes a test call, test tone, TTS check and booking exports.

## Project structure

```text
android/
  app/src/main/kotlin/com/voiceagent/mobile/
    admin/         Local staff dashboard and PIN gate
    audio/         Call-audio bridge, PCM channel, and recovery
    config/        On-device preferences and validation
    conversation/  Booking dialogue and deterministic state machine
    diagnostics/   Local failure policies and logs
    parser/        Language, intent, date, number, and booking-slot parsing
    persistence/   Room database, repositories, exports, and backups
    recovery/      Active-call recovery
    shell/         Wireless-ADB pairing and local helper lifecycle
    speech/        Recognition pipeline and Vosk model management
    telecom/       Android call service and call lifecycle
    tts/           Recorded, Android, LAN, and fallback speech output
  app/src/test/     JVM unit tests
  app/schemas/      Room schema snapshots
docs/               User guide, persistence, admin panel, TTS, release and hardening guides
roadmap.md          Verified progress log for the port and hardening work
```

## Data and network

The app does not require a cloud backend. Vosk language models are downloaded from alphacephei.com
when requested. The `lan` TTS option sends text to the configured local-network service; other
providers do not use that endpoint. Booking data and backups remain in app-managed local storage
unless a user exports or copies them elsewhere. See [booking persistence](docs/persistence.md),
[admin panel](docs/admin-panel.md) and [production hardening](docs/production-hardening.md) for
implementation details and device verification checklists.

## Documentation

| Document | Purpose |
| --- | --- |
| [User guide](docs/user-guide.md) | Staff walkthrough: install, first run, calls, admin, backups, troubleshooting. |
| [Admin panel](docs/admin-panel.md) | Admin tabs, security/PIN/biometric behavior, rotation and accessibility notes. |
| [Booking persistence](docs/persistence.md) | Room schema, booking flow, backup formats, restore validation, corrupt-DB recovery. |
| [TTS recordings](docs/tts-recordings.md) | Prompt recording locations, formats, and naming. |
| [Release](docs/release.md) | Local signing, release build, APK/AAB verification. |
| [Production hardening](docs/production-hardening.md) | Manual device/network/memory checklists and known hardware-blocked items. |
| [Manual validation checklist](docs/manual-validation-checklist.md) | Consolidated device/distribution checklist with evidence fields. |
| [Roadmap](roadmap.md) | Verified progress log, red-first hardening evidence, and remaining validation. |

## Verification status

Automated JVM verification (lint, unit tests, debug build, release checks) passes. Current baseline:
`:app:lintDebug` 0 errors / 17 warnings / 1 hint, `:app:testDebugUnitTest` 408/408 across 35 suites
(0 failures/errors/skips), `:app:assembleDebug` produces the debug APK. The following remain
**manual, hardware-blocked** checklist items and are not claimed as verified here: real-device
compatibility and two-way call audio, Vosk accuracy on live speech, low-memory behavior, process
recovery on a real device, audibility of manual tones, and on-device light/night appearance (the
test AVD's `system_server` crash-looped during visual checks). See
[docs/production-hardening.md](docs/production-hardening.md) for the full checklists.

All data stays on-device; no deployment, installation or publishing is performed by the build.
