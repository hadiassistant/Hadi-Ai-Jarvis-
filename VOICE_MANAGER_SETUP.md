# JARVIS Voice Manager — Setup, Audit & Architecture Guide

This guide documents the **in-app Voice Manager** built directly into JARVIS Private Personal Edition (`Settings → Open Voice Manager (Male & Female)`).

## 1. Initial Male Voice Audit (`101.mp3`)
- **Original File (Preserved Untouched):** `app/src/main/assets/voice_samples/101.mp3` (`574,750` bytes)
  - Copied unchanged from your upload (`/public/assets/aistudio/101_a7f0bf0c.mp3`).
- **Format:** MP3 (`fltp`), `320 kb/s`, `44100 Hz`, `2` channels (dual-mono: `L-R mean/max = -91.0 dB`).
- **Duration:** `14.36875 s` (`14.37 s`).
- **Loudness & Noise:** Mean `-20.9 dB` (`RMS -20.85 dB`), Max `0.0 dB` (`+0.035 dB` peak, **422 clipped samples**), noise floor `-38.3 dB`.
- **Spoken Content:** Clear Bengali speech by the owner with minor room noise / brief faint background around 0:02–0:03.
- **Prepared Compatible Copy:** `app/src/main/assets/voice_samples/101_prepared_24k_mono.wav` (`689,710` bytes)
  - Filtered with `highpass=f=80,volume=-1.5dB,alimiter=limit=0.84:level=disabled:attack=5:release=50`
  - Result: `24000 Hz`, mono, PCM16 (`384 kb/s`), mean `-22.5 dB`, max `-1.5 dB`, **0 clipping**.
- **Cloning Readiness Verdict:**
  - **Usable for zero-shot reference cloning (`USABLE_ZERO_SHOT`)** on F5-TTS (BN), Coqui XTTS-v2, or Chatterbox.
  - **Not sufficient yet for best-quality multi-emotion bilingual fine-tuning:** For best results, record **30–180 seconds** of clean, close-mic, zero-clipping solo speech in **both Bengali and English** using the in-app **Record Voice** button or upload via **Select File**.
  - **Honest Status:** Having `101.mp3` stored inside the app does **NOT** mean a neural voice clone has already been trained or deployed. Its status honestly remains **`SAMPLE_ONLY_NO_MODEL`** until you connect a real voice proxy and lock/verify a provider Voice ID.

## 2. Female Voice (Future Upload / Recording)
- **Initial State:** Strictly **`Not configured`** (`voiceId = ""`, no sample, no default or random female voice).
- **How to add later (zero code changes):**
  1. Open **Settings → Open Voice Manager (Male & Female)**.
  2. In card **B. FEMALE VOICE**, tap **Upload Voice** (uses Android Storage Access Framework `ACTION_OPEN_DOCUMENT` — zero broad storage permissions required) **or** tap **Record Voice** (requests `RECORD_AUDIO` at runtime).
  3. JARVIS validates duration/sample rate/channels, saves the original untouched inside private app storage (`filesDir/voice_profiles/female/original/`), and generates a peak-safe 24 kHz mono WAV copy inside `filesDir/voice_profiles/female/prepared/`.
  4. Preview the original audio (`Preview Sample`), choose language preference, connect your voice proxy, enroll or lock the real Voice ID, and tap **Test Voice** to verify.
  5. Use **Replace** or **Remove** anytime.

## 3. Strict No-Fallback & Bilingual Identity Rules
- **Android Default TTS, Google TTS, System Voices, and generic third-party voices are permanently disabled.**
- Placeholder IDs (`pinned-male-bn-bd`, `default`, `system`, `google`, `mock`, `demo`, etc.) are rejected both in the app and on the proxy (`HTTP 403`).
- When a selected voice model is missing or unreachable, JARVIS explicitly speaks/shows: `"স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না।"` and never swaps to another voice.
- **Bangla & English (`VoiceLanguageDetector`):** Automatically detects script (`bn-BD` / `en-US`) or obeys your per-profile preference (`AUTO_DETECT`, `BANGLA_BN_BD`, `ENGLISH_EN_US`, `BILINGUAL_BN_EN`) while **preserving the exact same locked speaker `voiceId`**.

## 4. Persistent Private Storage
- Originals: `filesDir/voice_profiles/{male|female}/original/`
- Compatible 24 kHz mono WAV copies: `filesDir/voice_profiles/{male|female}/prepared/`
- Metadata & encrypted proxy Bearer token: `JarvisStateStore` (Android Keystore **AES-256-GCM**).
- Removing the initial Male `101.mp3` sets `maleInitialSeedConsumed = true` so it will not resurrect on restart.

## 5. Voice Provider Options & Costs
Google AI Studio cannot host custom neural voice clones directly. Choose one real HTTPS backend:

### Option A — Free-First Self-Hosted Proxy (`LOCAL_OPEN_SOURCE_PROXY`)
- **Recommended Models:** F5-TTS (Bengali fine-tuned checkpoint), Coqui XTTS-v2, or Chatterbox.
- **Cost:** $0 API fee (runs on your own GPU PC or temporary Google Colab GPU).
- **Bridge:** Run `voice-proxy/local_tts_bridge_example.py` + `voice-proxy/server.js` with `VOICE_BACKEND_MODE=local_open_source` (now the proxy default) and `LOCAL_TTS_SERVER_URL=http://127.0.0.1:5002`.
- **HTTPS Exposure:** Use free Cloudflare Tunnel (`cloudflared tunnel`) or Tailscale Funnel — never expose plain `http://`.

### Option B — Optional Cloud Proxy (`ELEVENLABS_PROXY`)
- **Cost:** Paid / limited free monthly tier on ElevenLabs.
- **Security:** `ELEVENLABS_API_KEY` stays **exclusively server-side** on `voice-proxy/server.js` (`VOICE_BACKEND_MODE=elevenlabs`). Never place provider API keys inside the Android APK or source code.

### Connecting in the App
1. Open **Voice Manager → VOICE PROVIDER & PROXY**.
2. Select **Local Free Proxy** or **ElevenLabs Proxy**.
3. Enter your `https://...` proxy base URL and optional client Bearer token (stored encrypted at rest via AES-256-GCM).
4. Tap **Save & Verify Proxy** (calls `GET /health`).
5. Expand **Enroll Sample via Connected Proxy** (for proxies supporting `POST /enroll`) **or** paste your real enrolled Voice Model ID and tap **Lock ID**.
6. Tap **Test Voice** — the badge switches to **`Voice Active • Ready`** **only** after a real synthesis response succeeds.

## 6. Clear 5-Bucket Status Matrix (A / B / C / D / E)
| Bucket | Status | Items |
| :--- | :--- | :--- |
| **A** | **Implemented & Automated-Tested** | Male `101.mp3` bundled + cleaned 24 kHz WAV copy; Female `Not configured` default; `VoiceLanguageDetector`; `VoiceSampleStorage` quality rubric, sanitization & WAV header round-trip; `VoiceSystemState.isActiveVoiceUsable`; strict `java.net.URL` HTTPS proxy validation; strict no-fallback provider rules; AES-256-GCM encryption + tamper rejection + corrupt backup recovery (`ExampleRobolectricTest` **5/5 PASSED**); `ExampleUnitTest` **40/40 PASSED**; total **45/45 PASSED**; Android Lint (`0` errors); Clean Reproducible Debug APK (`24,785,476` B) & Release Kotlin compile PASS. |
| **B** | **Implemented, Needs Real Android Phone** | `VoiceManagerScreen` touch UX, `ActivityResultContracts.OpenDocument` SAF import, `AudioRecord` WAV recorder (`VoiceSampleRecorder` with read-error recovery & `cancelRecording()`), `MediaPlayer` preview/playback (synchronized stop lock & cache cleanup), Keystore AES-256-GCM persistence across reboot, live `AudioManager` speaker output. |
| **C** | **Waiting for Voice Model / Proxy Host** | Real neural voice clone creation from `101.mp3` (requires F5-TTS BN / XTTS-v2 / Chatterbox GPU server or ElevenLabs account), deployed HTTPS `voice-proxy`, and live `Test Voice` synthesis verification. |
| **D** | **Waiting for Owner Configuration** | Longer clean solo bilingual recordings (30–180 s recommended), Female voice sample upload/recording, HTTPS proxy URL (+ optional Bearer token), Firebase Console AI Logic & App Check debug token allow-list for sideloaded debug phones (`recaptcha_site_key` already present in `firebase_applet_config.xml`), and persistent release keystore (`my-upload-key.jks` + passwords). |
| **E** | **Environment / OS Limitations** | No emulator/ADB in build container; signed `assembleRelease` cannot complete without owner keystore; no bundled proprietary `.onnx`/Porcupine KWS model; Android 14+ blocks starting `microphone` FGS directly from `BOOT_COMPLETED`. |
