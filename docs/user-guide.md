# User guide

This guide is for hotel staff installing and operating the offline voice agent on an Android device.
The app answers a phone call locally, understands Polish or English with an on-device speech model,
collects booking details with a deterministic dialogue, asks the caller for explicit verbal
confirmation, and saves the booking to a local database. There is no account, backend or cloud
service to sign in to.

> Prototype / hardening build. Real-device call audio and speech accuracy still require manual
> validation; see [Verification status](../README.md#verification-status).

## Screenshots

Captured from a live emulator session (Android 15, Pixel 6 AVD) while following this guide.

| Step | Screenshot |
| --- | --- |
| Setup console with live agent state | ![Setup console](screenshots/setup-console.png) |
| Setup console in dark theme (follows the system dark mode) | ![First launch](screenshots/setup-launch.png) |
| Setup console, lower half (TTS, exports, test calls) | ![Setup console bottom](screenshots/setup-console-bottom.png) |
| "Set as default phone app" system dialog | ![Default dialer dialog](screenshots/setup-default-dialer-dialog.png) |
| Voice Agent radio selected in the "Set as default phone app?" dialog (grant not yet confirmed) | ![Default dialer selected](screenshots/setup-default-dialer-selected.png) |
| English Vosk model downloading (57%) | ![Model download](screenshots/setup-model-download.png) |
| Model installed ("English model installed: yes") | ![Model installed](screenshots/setup-model-installed.png) |
| TTS test running into the fallback chain | ![TTS fallback](screenshots/setup-tts-fallback.png) |
| Admin dashboard (counters, export, backup/restore) | ![Admin dashboard](screenshots/admin-dashboard.png) |
| Encrypted backup with passphrase entered (admin dashboard) | ![Encrypted backup](screenshots/admin-encrypted-backup.png) |
| Hotel profile form | ![Hotel tab](screenshots/admin-hotel.png) |
| Room inventory with capacity controls | ![Rooms tab](screenshots/admin-rooms.png) |
| Bookings tab (recent calls, cancellation reason) | ![Bookings tab](screenshots/admin-bookings.png) |
| Language tab | ![Language tab](screenshots/admin-language.png) |
| Dialogue tab | ![Dialogue tab](screenshots/admin-dialogue.png) |
| STT tab (Vosk offline / disabled) | ![STT tab](screenshots/admin-stt.png) |
| TTS tab (providers, fallback, LAN URL, timeout) | ![TTS tab](screenshots/admin-tts.png) |
| Models tab (Polish not installed, English installed) | ![Models tab](screenshots/admin-models.png) |
| PIN gate on reopening the admin panel | ![PIN gate](screenshots/admin-pin-gate.png) |
| Security tab with PIN saved | ![Security tab](screenshots/admin-security-pin-saved.png) |
| Diagnostics tab with the PIN-unlock audit entry | ![Diagnostics tab](screenshots/admin-diagnostics.png) |

## 1. Install and first run

1. Install `app-debug.apk` on an Android 11 (API 30) or newer device.
2. Open the app and grant the requested phone, audio and notification permissions.
3. On the setup screen, set the app as the default phone app so incoming calls reach it.
4. Configure Wireless debugging and pair the device if the setup screen asks for it. This launches
   the local call-audio helper; it does not send call audio off the device.
5. Choose **Polish** or **English**, then install the matching Vosk speech model. The download needs
   internet access once; recognition afterwards is fully offline.
6. Open the admin panel to set the hotel profile and room capacities before taking live calls.

The setup screen also offers a test call, a test tone, a TTS check and booking exports. Its status
panel shows the current default-dialer, helper, audio, STT, TTS and persistence state, plus live
partial transcripts and booking state.

## 2. Speaking to the agent

- The agent greets the caller, then asks for guest, date, room and contact details in the selected
  language. It uses fixed prompts spoken by the configured TTS provider.
- You can interrupt (barge in). If a field is unclear, the agent asks again up to the configured retry
  limit and then offers human review.
- **Nothing is saved until the caller says an explicit confirmation.** Only a completed dialogue with
  that confirmation creates a booking; a rejected or abandoned call leaves no booking behind.
- A confirmed booking is written with a generated reference such as `VA-20261130-00000001`, and a
  status history row is added. If the app is killed mid-call, the active-call snapshot restores the
  dialogue on restart instead of greeting the caller twice.

## 3. Languages and speech models

- The setup screen shows readable names (**Polish**, **English**, not `pl`/`en`). Changing the
  language takes effect on the next call and does not restart the app or drop an active call.
- The Install button is disabled while a model is downloading; a second tap cannot overwrite the
  download's progress. A download that survives a screen rotation keeps its state.
- Models are stored app-private. Delete and reinstall them from the admin panel's **Models** tab.
- Speech recognition can be disabled entirely in the admin panel; the agent then falls back to its
  configured human-review behaviour.

## 4. Admin panel

Open it from the setup screen with **Open admin panel**. It is a local dashboard with no server.
See [admin panel](admin-panel.md) for the full tab reference.

| Tab | Typical use |
| --- | --- |
| Dashboard | Check counters and status, export CSV, create or restore backups. |
| Hotel | Set name, address, front-desk phone and email. |
| Rooms | Change capacities, add or remove room types. |
| Bookings | Review calls and bookings, cancel a booking with a reason. |
| Language | Switch Polish/English. |
| Dialogue | Set the retry limit before human takeover. |
| STT | Choose offline Vosk or disable recognition. |
| TTS | Choose a provider, local fallback, optional LAN URL and timeout. |
| Models | Install or delete the PL/EN Vosk models. |
| Diagnostics | Read the live event log and clear it. |
| Security | Set or remove the 4–8 digit PIN and optional biometric unlock. |

- **PIN and biometrics:** the PIN is a local convenience gate, not a vault; only a salted digest is
  stored. Biometric unlock is effective only when a strong sensor exists, the flag is on and a PIN is
  configured. The Security screen shows this as `active`, `off` or `unavailable`.
- **Rotation and night mode:** form drafts and selections survive rotation; the PIN, unlock state,
  backup text and passphrases deliberately do not. The panel follows the system light/dark setting.
- **Accessibility:** radios, switches and the capacity buttons expose names to screen readers.

## 5. Exports, backups and restore

- CSV, plaintext `VBACKUP1` and encrypted `VBACKUP2` files are written to the app's external files
  directory (or internal storage if external storage is unavailable). Copy them off the device
  yourself if you need an off-device copy.
- `VBACKUP2` uses a passphrase of at least 8 characters. The passphrase is never stored and cannot be
  recovered by the app — keep it somewhere safe.
- Restore decodes and validates the whole snapshot before replacing any table, so an invalid backup
  leaves the database untouched. History rows must reference an existing booking and describe a
  permitted status transition; tampered or hand-edited backups are rejected. See
  [booking persistence](persistence.md) for the file formats and rules.

## 6. Privacy and data

- Call audio, transcripts, bookings, settings and backups stay on the device. Nothing is uploaded.
- The only network use is the one-time speech-model download and, if you explicitly enable it, the
  optional LAN TTS endpoint.
- No secret (PIN, backup passphrase) or pasted backup text is written to Android's saved-state
  bundle.

## 7. Troubleshooting

| Symptom | What to check |
| --- | --- |
| Install greyed out | A model download is already running; wait for it to finish. |
| STT status says model missing | Install the matching PL/EN model in the setup screen or Models tab. |
| Caller not reaching the agent | Confirm the app is the default phone app and the local audio helper is running. |
| Bookings not appearing | Check that the caller gave explicit confirmation and review Diagnostics for a rejected commit. |
| Restore fails with a passphrase error | Use the exact passphrase; ciphertext tampering or a wrong passphrase both fail authentication. |
| Restore reports an integrity failure | The backup has impossible history rows (orphan reference or forbidden status transition); it was not applied. |
| Room capacity will not decrease | Reduce reservations first or review the booking with that capacity. |

## 8. Emulator testing

The screenshots above come from a reproducible emulator session. To reproduce it on a workstation:

1. Install JDK 21, the Android SDK (platform `android-36.1`, build-tools `36.1.0`), the emulator and
   a `google_apis` x86_64 system image (Android 15/API 35 was used here), then create an AVD, e.g.
   `avdmanager create avd -n voiceagent_test -k "system-images;android-35;google_apis;x86_64" -d pixel_6`.
2. Build the debug APK (`:app:assembleDebug`) and install it: `adb install -r app-debug.apk`.
3. Launch the app, grant the runtime permissions, and follow [section 1](#1-install-and-first-run)
   through [section 5](#5-exports-backups-and-restore) exactly as on a phone.
4. Verify the same behaviours seen in the screenshots: default-dialer role grant, live language
   switch, Vosk model download and install, the TTS fallback chain, hotel-profile persistence,
   room-capacity changes, and the admin-panel PIN gate and audit log.

On an emulator the call-audio helper, real telephony routing and biometric unlock are unavailable
(the Security tab correctly reports `Biometric unlock: unavailable`); those remain real-device
checks (see [production hardening](production-hardening.md)).

## 9. Building and verifying

See [README](../README.md#build-and-test) for Gradle commands and the current verification baseline,
and [release](release.md) for signing. No build step installs, deploys or publishes the app.
