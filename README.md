# Voice Agent Mobile

![Platform](https://img.shields.io/badge/platform-Android%2011%2B-green)
![Language](https://img.shields.io/badge/language-Kotlin%202.0.21-blue)
![Status](https://img.shields.io/badge/status-prototype%20%2F%20hardening-orange)
![Tests](https://img.shields.io/badge/unit%20tests-408%20passing-success)

An **offline-first Android hotel voice agent**. Incoming calls are answered on-device: speech is
recognized locally, a deterministic (no-LLM) dialogue in Polish or English collects booking details,
the caller gives explicit verbal confirmation, and the booking is stored locally. It is a Kotlin
Android application with a local staff dashboard — not a hosted service — with no required backend,
cloud LLM, cloud STT, or external service.

> **Status: prototype / hardening build (`0.1.0`, version code 1).** The release variant is unsigned
> and no release artifact has been published. Several checks still require real hardware — see
> [Verification status](#verification-status).

---

## Table of contents

- [What it does](#what-it-does)
- [How it works](#how-it-works)
- [Screenshots](#screenshots)
- [Technology stack](#technology-stack)
- [Requirements](#requirements)
- [Build and test](#build-and-test)
- [Release signing](#release-signing)
- [First-run setup](#first-run-setup)
- [User guide](#user-guide)
- [Project structure](#project-structure)
- [Project map](#project-map)
- [Permissions](#permissions)
- [Data and network](#data-and-network)
- [Documentation](#documentation)
- [Verification status](#verification-status)
- [Known limitations](#known-limitations)
- [License](#license)

---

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

## Screenshots

Captured from a live emulator session (Android 15, Pixel 6 AVD) during interactive testing — see the
[user guide](docs/user-guide.md#screenshots) for the full annotated walkthrough.

| Setup console (default dialer not yet granted) | Admin panel — dashboard |
| :---: | :---: |
| ![Setup console](docs/screenshots/setup-console.png) | ![Admin dashboard](docs/screenshots/admin-dashboard.png) |

## Technology stack

Single Gradle module (`:app`). Versions as declared in the Gradle build files.

| Layer | Technology | Version |
| --- | --- | --- |
| Language | Kotlin (JVM target 17) | 2.0.21 |
| Build | Gradle (wrapper) | 8.13 |
| Build | Android Gradle Plugin | 8.13.2 |
| Build | KSP (Kotlin Symbol Processing) | 2.0.21-1.0.28 |
| UI | Jetpack Compose (BOM 2024.10.00) — Material 3, foundation, ui, tooling preview | BOM-managed |
| UI | androidx.activity-compose / activity-ktx | 1.9.3 |
| UI | androidx.core-ktx | 1.13.1 |
| UI | androidx.lifecycle (runtime-compose, viewmodel-compose) | 2.8.5 |
| UI | androidx.biometric | 1.1.0 |
| UI | androidx.fragment-ktx | 1.8.5 |
| Persistence | Room (runtime + KSP compiler, schema exported) | 2.6.1 |
| Speech | Vosk offline STT (`com.alphacephei:vosk-android`) | 0.3.75 |
| Telephony shell | libadb-android (`com.github.MuntashirAkon`, JitPack) | 3.1.1 |
| Crypto/TLS | Conscrypt Android | 2.5.3 |
| Crypto/TLS | BouncyCastle `bcpkix-jdk15to18` | 1.81 |
| Platform | hiddenapibypass (`org.lsposed.hiddenapibypass`) | 6.1 |
| TTS | Platform Android TTS, recorded WAV prompts, LAN HTTP endpoint, Sherpa/Piper seam | — |
| Testing | JUnit 4 / org.json (JVM unit tests) | 4.13.2 / 20231013 |

Toolchain targets: compileSdk **36.1** (Android 16 minor release), build-tools **36.1.0**,
minSdk **30** (Android 11), targetSdk **35**.

## Requirements

- JDK 21 as the Gradle JVM. The build does not enforce a JDK version through toolchains (Kotlin/Java
  bytecode target is 17); JDK 21 was used for the verification in this README. Gradle 8.13 via the
  included wrapper, Android Gradle Plugin 8.13.2, Kotlin 2.0.21, KSP `2.0.21-1.0.28`.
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
.\gradlew.bat :app:assembleDebug                                    # build the debug APK
.\gradlew.bat :app:lintDebug                                        # static analysis
.\gradlew.bat :app:testDebugUnitTest                                # JVM unit tests
.\gradlew.bat :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat :app:check                                            # debug + release checks
```

On macOS/Linux use `./gradlew` with the same arguments. The debug APK is written to
`android/app/build/outputs/apk/debug/app-debug.apk`. Build outputs and `local.properties` are
gitignored. The unit tests are plain JVM tests; device-dependent behavior — default-phone-app
selection, wireless debugging, call-audio routing and installed speech/TTS voices — must be verified
on a supported Android phone or an emulator (see [User guide](docs/user-guide.md#emulator-testing)).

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

For a step-by-step walkthrough of installation, calls, the admin panel and backups — with
screenshots from a live emulator session — see the [user guide](docs/user-guide.md).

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

## User guide

The complete staff walkthrough lives in [docs/user-guide.md](docs/user-guide.md). It covers:

| Section | Contents |
| --- | --- |
| [Install and first run](docs/user-guide.md#1-install-and-first-run) | APK install, permissions, default dialer, wireless debugging, speech models |
| [Speaking to the agent](docs/user-guide.md#2-speaking-to-the-agent) | The booking dialogue, barge-in, confirmation, booking references |
| [Languages and speech models](docs/user-guide.md#3-languages-and-speech-models) | PL/EN selection, model install/delete |
| [Admin panel](docs/user-guide.md#4-admin-panel) | Dashboard, hotel profile, rooms, bookings, dialogue, STT/TTS, models, diagnostics, security |
| [Exports, backups and restore](docs/user-guide.md#5-exports-backups-and-restore) | CSV, VBACKUP1/2 formats, passphrase rules, restore validation |
| [Privacy and data](docs/user-guide.md#6-privacy-and-data) | What stays on the device, what uses the network |
| [Troubleshooting](docs/user-guide.md#7-troubleshooting) | Symptom → check table |
| [Emulator testing](docs/user-guide.md#8-emulator-testing) | Reproducing the verification session on an Android emulator |
| [Building and verifying](docs/user-guide.md#9-building-and-verifying) | Gradle commands and the verification baseline |

## Project structure

Single Gradle module (`:app`); the repository root holds the Android project and documentation.

```text
android/
  app/src/main/kotlin/com/voiceagent/mobile/
    admin/ Local staff dashboard, PIN gate and admin security (admin/security)
    audio/ Call-audio bridge, PCM channel, and recovery
    config/ On-device preferences and validation
    conversation/ Booking dialogue and deterministic state machine
    diagnostics/ Local failure policies and logs
    parser/ Language, intent, date, number, and booking-slot parsing
    persistence/ Room database, repositories, exports, and backups
      persistence/core/ Backup codec, CSV export, status machine, inventory allocator
    recovery/ Active-call recovery
    shell/ Wireless-ADB pairing and local helper lifecycle
    speech/ Recognition pipeline and Vosk model management
    telecom/ Android call service and call lifecycle
    tts/ Recorded, Android, LAN, and fallback speech output
  app/src/test/ JVM unit tests (35 suites)
  app/schemas/ Room schema snapshots
docs/ User guide, persistence, admin panel, TTS, release and hardening guides
docs/screenshots/ Emulator session screenshots referenced by the user guide
roadmap.md Verified progress log for the port and hardening work
```

## Project map

The repository ships a generated **knowledge-graph map of the code**, produced with
[Graphify](https://pypi.org/project/graphifyy/) (`pip install graphifyy`). The code pass is fully
local and deterministic — tree-sitter parses every Kotlin/Java/XML source into a graph of files,
functions, classes, call and import edges; no model is involved and nothing leaves the machine.

| Artifact | What it is |
| --- | --- |
| [`graphify-out/graph.html`](graphify-out/graph.html) | Interactive visual map — open in a browser, search and traverse nodes and edges. |
| [`graphify-out/GRAPH_REPORT.md`](graphify-out/GRAPH_REPORT.md) | Generated highlights: core abstractions, cross-module connections, import-cycle check. |
| [`graphify-out/graph.json`](graphify-out/graph.json) | The full graph (2,229 nodes, 6,168 edges, 118 communities) for offline querying. |

Highlights from the latest run (built from commit `94da0f38`, 96% of edges `EXTRACTED` directly
from source, no import cycles detected):

| Core abstraction (god node) | Edges |
| --- | --- |
| `PersistenceTest` | 93 |
| `BookingSession` | 70 |
| `PersistenceSnapshot` | 65 |
| `TtsOutputRouter` | 59 |
| `BookingTextParserTest` | 56 |
| `BookingEntity` | 46 |
| `TtsPipelineTest` | 45 |
| `BookingRepository` | 43 |
| `VoiceAgentApplication` | 41 |
| `AdminViewModel` | 38 |

With the tool installed (`pip install graphifyy`), the graph is queryable from the repo root:

```bash
graphify query "how does a confirmed booking reach the database"   # path-style answers
graphify callers commitBooking                                     # every call site into a function
graphify explain TtsOutputRouter                                   # node + neighbors
graphify cycles                                                    # circular imports (none)
graphify tree                                                      # collapsible D3 tree HTML
```

Regenerate after code changes (no API cost, deterministic):

```bash
graphify extract . --code-only      # rebuild the graph from source
graphify cluster-only . --no-label  # re-cluster and refresh graph.html + GRAPH_REPORT.md
```

## Permissions

Declared in [`AndroidManifest.xml`](android/app/src/main/AndroidManifest.xml) and why they are
needed:

| Permission | Purpose |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` | One-time Vosk model download; wireless-debugging discovery; optional LAN TTS endpoint |
| `CALL_PHONE`, telephony feature (not required) | Test calls and call handling when telephony is present |
| `POST_NOTIFICATIONS` | Call/agent status notifications |
| `USE_BIOMETRIC` | Optional biometric unlock for the admin panel |
| `FOREGROUND_SERVICE` | Pairing foreground service during wireless-debugging setup |
| `RECEIVE_BOOT_COMPLETED` | Restart the local helper after boot or app update |
| `WRITE_SECURE_SETTINGS` (protected) | Self-granted during the wireless-debugging shell flow so the helper can read/adjust secure settings; no other component grants it |

## Data and network

The app does not require a cloud backend. Vosk language models are downloaded from alphacephei.com
when requested. The `lan` TTS option sends text to the configured local-network service; other
providers do not use that endpoint. Booking data and backups remain in app-managed local storage
unless a user exports or copies them elsewhere. See [booking persistence](docs/persistence.md),
[admin panel](docs/admin-panel.md) and [production hardening](docs/production-hardening.md) for
implementation details and device verification checklists.

**Network transparency:** the manifest enables app-wide cleartext HTTP (`usesCleartextTraffic`) so
the optional, administrator-configured LAN TTS endpoint can be reached over plain HTTP on a local
network. The only hard-coded HTTPS host is alphacephei.com (model downloads). Everything else —
call audio, transcripts, bookings, settings, backups — stays on the device.

## Documentation

| Document | Purpose |
| --- | --- |
| [User guide](docs/user-guide.md) | Staff walkthrough: install, first run, calls, admin, backups, troubleshooting, emulator testing. |
| [Admin panel](docs/admin-panel.md) | Admin tabs, security/PIN/biometric behavior, rotation and accessibility notes. |
| [Booking persistence](docs/persistence.md) | Room schema, booking flow, backup formats, restore validation, corrupt-DB recovery. |
| [TTS recordings](docs/tts-recordings.md) | Prompt recording locations, formats, and naming. |
| [Release](docs/release.md) | Local signing, release build, APK/AAB verification. |
| [Production hardening](docs/production-hardening.md) | Manual device/network/memory checklists and known hardware-blocked items. |
| [Manual validation checklist](docs/manual-validation-checklist.md) | Consolidated device/distribution checklist with evidence fields. |
| [Roadmap](roadmap.md) | Verified progress log, red-first hardening evidence, and remaining validation. |

## Verification status

Automated JVM verification (lint, unit tests, debug build) passes. Current baseline (re-verified on
this machine): `:app:lintDebug` 0 errors / 17 warnings / 1 hint, `:app:testDebugUnitTest` 408/408 passing across
35 suites (0 failures/errors/skips), and `:app:assembleDebug` produces the debug APK. The following
remain **manual, hardware-blocked** checklist items and are not claimed as verified here: real-device
compatibility and two-way call audio, Vosk accuracy on live speech, low-memory behavior, process
recovery on a real device, audibility of manual tones, and full light/night visual polish on a real
panel. See [docs/production-hardening.md](docs/production-hardening.md) for the full checklists.

**Emulator session evidence:** a live Android 15 (Pixel 6 AVD) session installed and launched the
app, granted permissions, exercised the setup console and the full admin panel, and captured the
screenshots in [docs/screenshots](docs/screenshots/) and the
[user guide](docs/user-guide.md#screenshots). No call-audio round trip or speech-model recognition
was exercised on the emulator; those remain hardware-device checks.

## Known limitations

- **Prototype status.** No release artifact is published and the release variant is unsigned until a
  keystore is configured locally.
- **Hardware-blocked checks** listed under [Verification status](#verification-status) need a real
  phone: default-dialer call routing, two-way call audio, live-speech recognition accuracy, process
  recovery and low-memory behavior.
- **PIN strength.** The admin PIN is a local convenience gate (see
  [docs/admin-panel.md](docs/admin-panel.md)); treat the device's own lock screen as the primary
  protection.
- **Cleartext HTTP** is enabled app-wide for the optional LAN TTS endpoint (see
  [Data and network](#data-and-network)).
- **No CI pipeline yet** — verification is run locally with the commands above; see
  [roadmap.md](roadmap.md) for the hardening history.

## License

No license has been attached yet. All rights are reserved by the repository owner until one is
chosen (e.g. MIT or Apache-2.0 for an open-source release).

---

All data stays on-device; no deployment, installation or publishing is performed by the build.
