# voice-agent-mobile

An Android phone-call assistant for hotel room reservations. The app handles booking conversations in
Polish or English, checks and records bookings on the device, and provides a local staff dashboard.
It is a Kotlin Android application, not a hosted service; there is no required backend.

## What it does

- Integrates with Android Telecom as the default phone app and routes call audio to the on-device
  agent.
- Uses offline Vosk speech recognition after the selected language model has been installed.
- Runs a deterministic booking dialogue that collects guest, date, room, and contact details, validates
  booking information, and asks the caller to confirm before saving.
- Speaks fixed prompts from optional WAV recordings and supports Android TTS, an optional
  administrator-configured LAN TTS endpoint, a Sherpa extension point, and silent output. Configured
  fallbacks are used when an engine is unavailable.
- Stores calls, confirmed bookings, room inventory, and booking status history in a local Room
  database. Staff can review bookings, manage inventory, export CSV, and create or restore backups
  from the admin panel.
- Includes local diagnostics and recovery for interrupted calls, helper-process failures, and database
  corruption.

Speech models are downloaded on demand and are not bundled in the APK. Call audio, bookings, settings,
and backups are handled locally; the optional LAN TTS provider sends synthesis requests to the
configured endpoint.

## Requirements

- Android Studio with Android SDK Platform 36 and Build Tools 36.1.0.
- JDK 17 (the Gradle wrapper uses Gradle 8.13).
- An Android 11 (API 30) or newer phone for installation; telephony hardware is optional for building.
- For real call-audio operation, a compatible phone that allows the app to become the default phone
  app and supports the setup flow shown in the app. Wireless debugging is used to launch the local
  call-audio helper.

## Build and test

Open the `android` directory in Android Studio, or run the Gradle wrapper from that directory:

```shell
# macOS/Linux
./gradlew testDebugUnitTest
./gradlew assembleDebug

# Windows PowerShell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. The unit tests are
JVM tests. Device-dependent behavior—including default-phone-app selection, wireless debugging,
call-audio routing, and installed speech/TTS voices—must be verified on a supported Android phone.

## First-run setup

1. Install the debug APK and open the app.
2. Follow the setup screen to set the app as the default phone app and configure Wireless debugging
   for the local audio helper.
3. Choose Polish or English and install the matching Vosk speech model. Model downloads require
   internet access; recognition runs on-device after installation.
4. Optionally add language-specific prompt recordings or select/configure another TTS provider.
5. Grant the requested Android permissions and test on a device before relying on call handling.

The setup screen also includes a test call, test tone, TTS check, and booking exports. For exact audio
recording locations and formats, see [TTS recordings](docs/tts-recordings.md).

## Project structure

```text
android/
  app/src/main/kotlin/com/voiceagent/mobile/
    admin/         Local staff dashboard
    audio/         Call-audio bridge, PCM channel, and recovery
    conversation/  Booking dialogue and state machine
    parser/        Language, intent, date, number, and booking-slot parsing
    persistence/   Room database, repositories, exports, and backups
    recovery/      Active-call recovery
    shell/         Wireless-ADB pairing and local helper lifecycle
    speech/        Recognition pipeline and Vosk model management
    telecom/       Android call service and call lifecycle
    tts/           Recorded, Android, LAN, and fallback speech output
  app/src/test/     JVM unit tests
  app/schemas/      Room schema snapshots
docs/               Persistence, admin panel, TTS, and hardening guides
```

## Data and network

The app does not require a cloud backend. The Vosk language models are downloaded from alphacephei.com
when requested. The `lan` TTS option sends text to the configured local-network service; other
providers do not use that endpoint. Booking data and backups remain in app-managed local storage
unless a user exports or copies them elsewhere. See [booking persistence](docs/persistence.md) and
[production hardening](docs/production-hardening.md) for implementation details and device
verification checklists.
