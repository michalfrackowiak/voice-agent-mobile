# Admin panel

Phase 6 adds a local Jetpack Compose admin console. Open it from the setup screen with
**Open admin panel**. It has no server component; all settings live in `SharedPreferences` and all
data comes from the local Room database.

## Screens

| Tab | What staff can do |
| --- | --- |
| Dashboard | See booking/call/capacity counters, current STT/TTS/persistence status, refresh data, export CSV, create encrypted `VBACKUP2` or legacy `VBACKUP1` backups, and paste a backup with its passphrase to restore. |
| Hotel | Edit hotel name, address, front-desk phone and email. |
| Rooms | Change room capacities, add a room type, and remove a type with no active reservations. |
| Bookings | Review bookings and calls, and cancel a booking with a reason. Cancellations append a history row. |
| Language | Select Polish or English. The next call uses the selection immediately. |
| Dialogue | Set the retry limit (1-6) before human takeover. The running deterministic state machine is updated live without restarting the app or losing active calls. |
| STT | Choose offline Vosk or disable recognition entirely. No cloud STT is offered. |
| TTS | Select `recorded`, `android`, `lan`, `sherpa` or `silent`, toggle local fallback, configure the optional LAN URL and timeout. Changes rebuild the local router. |
| Models | Install/delete the small Vosk PL/EN models. Downloads come from alphacephei.com and are stored app-private; no model is bundled. Install is disabled while a model is downloading, so a second tap cannot overwrite the first download's progress. |
| Diagnostics | View live STT/TTS/persistence status, a rolling local event log, and clear that log. |
| Security | Set/remove a 4-8 digit PIN and optionally allow strong biometric unlock. A status line reports whether unlock is `active`, `off` or `unavailable`. |

Language and status text use readable names (`Polish`, `English`) rather than raw `pl`/`en` codes.
Form drafts and selections survive rotation; the admin PIN, unlock state, backup/restore text and
passphrases deliberately do not, so no secret or pasted guest data is written to saved state.

Controls expose accessible names for screen readers: the language, STT and TTS radios, the fallback
and biometric switches, and the capacity `-`/`+`/`Remove` buttons (each naming its room type).

The admin screen uses Material 3 light or dark colours according to the system night mode. There is
no in-app theme toggle; the XML setup screens follow the same system setting through `values-night`.

## PIN and biometrics

The PIN is a local convenience gate, not a high-security vault. Only a salted SHA-256 digest is
stored in `SharedPreferences`; the plain PIN is never kept. If biometrics are enabled and a strong
sensor is available, the unlock screen offers `BiometricPrompt`; otherwise staff use the PIN.
Biometric unlock is only effective when all three hold: a strong sensor exists, the stored flag is on,
and a PIN is configured. The Security switch and status line show that effective state; saving does
not silently clear the stored flag.

## Files and exports

CSV, `VBACKUP1` and `VBACKUP2` files created from the dashboard go to
`/sdcard/Android/data/com.voiceagent.mobile/files/exports/` (or internal `files/exports/` if
external storage is unavailable). The encrypted backup uses a passphrase of at least 8 characters;
it is never stored and must be supplied again on restore. Restore decodes and authenticates the whole
snapshot before replacing any table, so an invalid backup leaves the database untouched.

## Implementation notes

- UI: Jetpack Compose with Material 3 and Kotlin 2.0 Compose compiler.
- State: `AdminViewModel` exposes `StateFlow`s; all database and model work runs on `Dispatchers.IO`.
- Event log: `DiagnosticsLog` is an in-memory ring buffer subscribed to the local event bus.
- No deployment, publishing or remote configuration is part of this phase.
