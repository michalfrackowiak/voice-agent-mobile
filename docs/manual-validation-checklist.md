# Manual validation checklist

This checklist covers work that cannot be fully verified in CI/JVM-only runs. Execute on real
hardware (or a stable device/emulator where noted). Record evidence in `roadmap.md` only after the
check passes.

## Build baseline (before device checks)

- [ ] JDK 21 is available and `~/.gradle/gradle.properties` `org.gradle.java.home` points to it.
- [ ] From `android/`: `.\gradlew.bat --rerun-tasks :app:lintDebug :app:testDebugUnitTest :app:assembleDebug`
  - [ ] Lint: 0 errors (warnings/hints recorded).
  - [ ] Tests: 408/408 (or current baseline) passing, 0 failures/errors/skips.
  - [ ] Debug APK built.

## Device-only validation

### Telecom / call audio
- [ ] Two-way audio on a live carrier/Telecom call.
- [ ] Default dialer role granted and call routed through `VoiceAgentInCallService` on target Android versions.
- [ ] No audio routing regression on speaker/Bluetooth/headset (if supported by device).

### Speech / TTS
- [ ] Vosk PL model installed; Polish recognition accurate enough in realistic noise.
- [ ] Vosk EN model installed; English recognition accurate enough in realistic noise.
- [ ] Confirmation/notification tones are audible and not disruptive.
- [ ] TTS fallback path works when selected provider is unavailable (see production-hardening checklist).

### Resilience / recovery
- [ ] Low-memory trimming during active use/call does not crash; required engines recover lazily.
- [ ] Process-restart recovery during a live call restores session, avoids duplicate greeting, and avoids duplicate commit.
- [ ] Helper watchdog: kill shell helper during call; audio recovers within bounds; bounded stop after retry limit.
- [ ] Network loss: active call continues over loopback; restart behavior matches `docs/production-hardening.md`.
- [ ] DB corruption: invalid DB quarantined as `*.corrupt-*`; app boots with seeded DB; backup restore works.

### UI / accessibility
- [ ] Setup/admin screens readable in light mode.
- [ ] Setup/admin screens readable in dark/system-night mode.
- [ ] Rotation preserves non-secret drafts/selections; secrets/PII are not persisted in saved-state.

## Distribution readiness (no deploy/publish)

- [ ] Production keystore generated outside repo (not the local dev key).
- [ ] `android/local.properties` configured locally with release properties (gitignored; never commit).
- [ ] `.\gradlew.bat :app:assembleRelease :app:bundleRelease` succeeds.
- [ ] `apksigner verify --print-certs android/app/build/outputs/apk/release/app-release.apk` shows intended production cert.
- [ ] `jarsigner -verify -verbose -certs android/app/build/outputs/bundle/release/app-release.aab` shows same cert fingerprint.
- [ ] Play App Signing / upload-key decision documented if publishing is planned.

## Evidence to capture

- Device model, Android version, build/commit hash.
- Command outputs (lint/test/build/verify).
- Pass/fail for each checklist item and any logs/screenshots kept outside secrets.
- Update `roadmap.md` and relevant docs only after checks pass.
