# TTS recordings

Phase 4 uses a hybrid output engine. Fixed prompts are played from WAV files; dynamic confirmation
readbacks (dates, numbers, names) go through an optional local/system TTS engine. No neural TTS
model or network service is required.

## Where to put the files

The app checks two roots, in this order:

1. Internal: `/data/data/com.voiceagent.mobile/files/tts/<pl|en>/`
2. External (convenient for `adb push`):
   `/sdcard/Android/data/com.voiceagent.mobile/files/tts/<pl|en>/`

Example:

```bash
adb push recordings/pl/. /sdcard/Android/data/com.voiceagent.mobile/files/tts/pl/
adb push recordings/en/. /sdcard/Android/data/com.voiceagent.mobile/files/tts/en/
```

The setup console shows `Recordings installed: N/16` for the selected language. If a file is
missing or unreadable, the router falls back to the next configured engine.

## Recording format

- WAV (RIFF), 16 kHz mono PCM16 preferred; the decoder also accepts 8/24/32-bit PCM, 32-bit float,
  other sample rates and stereo. The app downmixes and resamples to 16 kHz mono PCM16.
- Aim for a natural receptionist voice, consistent loudness, about -3 dBFS peak, no clipping and
  ~150 ms of silence at the start/end so the first syllable is not cut by barge-in gating.
- File names must match exactly (lowercase with underscores).

## Polish (`pl`)

| File | Text |
| --- | --- |
| `pl_greeting.wav` | Dzień dobry, mówi automatyczny asystent recepcji. Chciałbym pomóc w rezerwacji pokoju. |
| `pl_ask_dates.wav` | Na jakie daty chcieliby Państwo zarezerwować pokój? Proszę podać datę przyjazdu i wyjazdu. |
| `pl_ask_guests.wav` | Ile osób dorosłych i ile dzieci będzie przebywać w pokoju? Proszę też podać liczbę pokoi. |
| `pl_ask_guest_name.wav` | Na jakie nazwisko zarezerwować pokój? |
| `pl_ask_phone.wav` | Jaki jest numer telefonu do kontaktu? |
| `pl_ask_what_to_change.wav` | Proszę powiedzieć, którą informację mamy zmienić. |
| `pl_repeat.wav` | Przepraszam, nie zrozumiałem. Proszę powtórzyć. |
| `pl_human_takeover.wav` | Przekierowuję rozmowę do recepcji. Dziękuję za telefon. |
| `pl_confirmed.wav` | Dziękuję, rezerwacja została potwierdzona. Szczegóły zostaną przekazane recepcji. |
| `pl_past_check_in.wav` | Proszę podać datę przyjazdu w przyszłości. |
| `pl_invalid_date_order.wav` | Data wyjazdu musi być późniejsza niż data przyjazdu. Proszę powtórzyć daty. |
| `pl_low_confidence.wav` | Nie jestem pewien, czy dobrze zrozumiałem. Proszę powtórzyć wolniej. |
| `pl_greeting_short.wav` | Dzień dobry, w czym mogę pomóc? |
| `pl_please_wait.wav` | Proszę chwilę poczekać. |
| `pl_confirm_details.wav` | Czy mogę potwierdzić szczegóły rezerwacji? |
| `pl_thank_you.wav` | Dziękujemy za telefon. |

## English (`en`)

| File | Text |
| --- | --- |
| `en_greeting.wav` | Good morning, this is the automated reception assistant. I can help you book a room. |
| `en_ask_dates.wav` | What dates would you like to book? Please give the arrival and departure dates. |
| `en_ask_guests.wav` | How many adults and children will be staying, and how many rooms do you need? |
| `en_ask_guest_name.wav` | What name should the reservation be under? |
| `en_ask_phone.wav` | What is your contact phone number? |
| `en_ask_what_to_change.wav` | Please tell me which detail you would like to change. |
| `en_repeat.wav` | Sorry, I did not understand. Please repeat that. |
| `en_human_takeover.wav` | I am transferring you to reception. Thank you for calling. |
| `en_confirmed.wav` | Thank you, the booking is confirmed. The details will be passed to reception. |
| `en_past_check_in.wav` | Please give an arrival date in the future. |
| `en_invalid_date_order.wav` | The departure date must be after the arrival date. Please repeat the dates. |
| `en_low_confidence.wav` | I am not certain I understood. Please repeat that more slowly. |
| `en_greeting_short.wav` | Good morning, how may I help you? |
| `en_please_wait.wav` | Please wait a moment. |
| `en_confirm_details.wav` | May I confirm your booking details? |
| `en_thank_you.wav` | Thank you for calling. |

## Providers and fallback

The setup console cycles through `recorded`, `android`, `lan`, `sherpa` and `silent`:

- `recorded` (default): fixed prompts from the files above, followed by Android TTS for dynamic
  readbacks when an offline voice is available.
- `android`: `TextToSpeech.synthesizeToFile` with a verified **offline** PL/EN voice. Fails cleanly
  when no offline voice is installed; in that case dynamic readbacks are reported as unavailable
  rather than sent to a cloud service.
- `lan`: optional adapter, configured with a base URL in the console. Contract:
  `GET /health` -> 2xx, `POST /synthesize` with `{"text": ..., "language": "pl|en"}` returning WAV
  or raw 16 kHz mono PCM16. Connection/read timeouts come from the TTS settings.
- `sherpa`: extension seam only; no native runtime is bundled.
- `silent`: intentionally produces no audio.

When `TTS fallback` is on, a failed primary provider is followed by `recorded`; `silent` always
terminates the chain. Up to 24 synthesized results are cached per call to avoid repeat synthesis.
Caller speech sustained for roughly 80 ms after playback starts interrupts and clears agent audio.
