# JARVIS Private Personal Edition (Native Android — Kotlin & Jetpack Compose)

A private, Bengali-first Android AI assistant built around the preserved Golden/Orange 3D Holographic Core and 10 rotating tabs, combining Gemini intelligence (via Firebase AI Logic), real Android Phone Operator controls, a **real `FOREGROUND_SERVICE_MICROPHONE` Always Listening loop**, **2-stage Wake Word Verification (`WakeWordVerificationEngine`) with 4 listening modes**, dynamic aliases, emotional speech planning, **18-check honest self-diagnostics (including Speaker & real AES-256-GCM encryption checks)**, a **free-first dual-mode voice proxy**, and a **strict two-voice-only identity policy**.

- **Application ID:** `com.aistudio.auravoice.mzkqrx`
- **Namespace:** `com.example`
- **Version:** `versionCode = 2`, `versionName = "1.1"`
- **Firebase Project:** `gen-lang-client-0958108117` (Firebase AI Logic + build-variant isolated App Check — **no `GEMINI_API_KEY` in APK** and **no debug App Check provider in release builds**)

## Key Capabilities & Honest Architecture

### 1. Real Always Listening Microphone Foreground Service & 4 Modes
- Uses Android `foregroundServiceType="microphone"` (`FOREGROUND_SERVICE_MICROPHONE` + `WAKE_LOCK`).
- **4 Explicit Listening Operating Modes:** `WAKE_WORD` (privacy-safe default), `CONTINUOUS_COMMAND`, `ALWAYS_LISTENING`, and `MANUAL_MIC`.
- **2-Stage Loop:** `LocalAudioWakeEngine` (100% offline `AudioRecord` + adaptive noise floor + ZCR/RMS VAD pre-gate + read-error recovery) → releases `AudioRecord` → offline-preferred `SpeechRecognizer` (`bn-BD` / `en-US`) → `WakeWordVerificationEngine` (permanent `"JARVIS"` + Bengali/phonetic variants + enabled dynamic aliases + adjustable confidence threshold `0.30..0.90`, default `0.55`) → unified command bus → AI / real Android action → Authorized Voice output with **Echo Guard + 420 ms tail suppression** → auto-resumes local VAD listening.
- Note: Dedicated tiny neural `.onnx` / Porcupine DSP KWS binaries are not bundled in this open-source APK.
- **Honest Android OS Limits:** Android 14+ (API 34+) blocks starting `microphone` foreground services directly from `BOOT_COMPLETED`, so JARVIS posts a tap-to-resume notification on reboot.

### 2. Strict Two-Voice-Only Policy (No Fallback Voices)
- Android Default TTS, Google TTS, System Voices, and generic third-party voices are **permanently disabled** for speech output.
- Placeholder IDs (`pinned-male-bn-bd`, `pinned-female-bn-bd`, `default`, `google-*`, etc.) are rejected both in app code (with explicit error feedback) and on the backend proxy (`HTTP 403`).
- `SpeechRecognizer` (`bn-BD` / `en-US`) is used strictly for **input (STT)** only.
- If an authorized Voice ID is missing, the proxy is unconfigured, the phone is offline, or the provider fails, JARVIS clearly reports: `"স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না।"` and **never** switches to another voice.

### 3. Free-First Dual-Mode Voice Proxy (`voice-proxy/`)
- **`VOICE_BACKEND_MODE=local_open_source`** (default): 100% free self-hosted F5-TTS (BN) / Coqui XTTS-v2 / Chatterbox bridge via `LOCAL_TTS_SERVER_URL` (includes optional FastAPI adapter `voice-proxy/local_tts_bridge_example.py` on port `5002`; automatically passes upstream HTTP `404` on `/tts/stream` so Android retries `/tts` cleanly). Expose securely over HTTPS via free Cloudflare Tunnel or Tailscale Funnel.
- **`VOICE_BACKEND_MODE=elevenlabs`** (optional): Uses `ELEVENLABS_API_KEY` server-side only.
- See `VOICE_MANAGER_SETUP.md` (in-app Voice Manager, `101.mp3` audit, Female upload workflow, and A/B/C/D/E status matrix).

### 4. Permanent In-App Voice Manager & Hardened Local Storage
- Independent **A. MALE VOICE** (pre-seeded with owner's `101.mp3` + prepared 24 kHz mono WAV copy, status honestly `SAMPLE_ONLY_NO_MODEL`) and **B. FEMALE VOICE** (initially `Not configured` — zero default/random female voice).
- Full lifecycle: Upload/Select Audio (`ACTION_OPEN_DOCUMENT`), Record Voice (`AudioRecord` WAV with error recovery & cancel cleanup), Sample Preview, Test Voice, Activate, Replace, Remove, Language Settings, Lock Model ID, and optional Proxy Enrollment.
- Persistent private storage (`filesDir/voice_profiles/{male|female}/{original|prepared}/`) + hardened **Android Keystore AES-256-GCM** `JarvisStateStore` (no silent plaintext downgrade if Keystore fails, strict IV/ciphertext bounds checks, corrupt-file backup recovery, and honest envelope status reporting in diagnostics).

## Project Layout
```
├── app/                       # Native Android Kotlin/Compose app (debug/release App Check split, Voice Manager, 18-check diagnostics)
├── voice-proxy/               # Zero-dependency Node 20+ dual-mode HTTPS proxy (default local_open_source) + local_tts_bridge_example.py (port 5002)
├── voice-enrollment/          # prepare_audio.sh, demucs_clean.sh, audit & free cloning matrix guide
├── .github/workflows/         # GitHub Actions CI (unit tests, Debug APK, optional Signed Release APK)
├── VOICE_MANAGER_SETUP.md     # Voice Manager guide, 101.mp3 audit & A/B/C/D/E status matrix
├── SIGNING_AND_SETUP.md       # Persistent keystore, Firebase & proxy setup guide
├── TEST_REPORT.md             # Exact verified test results (45/45 automated) & real-device gaps
├── FINAL_BUILD_STATUS.md      # Current verified build status & master-repair changelog
└── FINAL_COMPLETION_REPORT.md # Honest Bengali final completion report (A/B/C/D/E buckets)
```

## Build Instructions
Requirements: **JDK 21** (required for Robolectric 4.16.1 + Android API 36 unit tests), **Android SDK (API 36)**, Gradle wrapper (`./gradlew`).

```bash
# If building outside AI Studio from an exported ZIP without debug.keystore:
keytool -genkeypair -v -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
chmod +x gradlew
./gradlew :app:clean :app:testDebugUnitTest :app:assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk (24,785,476 bytes, reproducible)
```

For a **Signed Release APK** (requires your persistent keystore — never commit `.jks` files):
```bash
export KEYSTORE_PATH="$PWD/my-upload-key.jks"
export STORE_PASSWORD="<your-store-password>"
export KEY_PASSWORD="<your-key-password>"
export VOICE_PROXY_BASE_URL="https://YOUR_PROXY_HOST"
./gradlew :app:assembleRelease
```
Note: `recaptcha_site_key` is already configured in `app/src/main/res/values/firebase_applet_config.xml` for Firebase App Check reCAPTCHA Enterprise in release builds.

## Firebase Console Checklist (Owner Action)
1. Open [Firebase Console](https://console.firebase.google.com/) → project `gen-lang-client-0958108117`.
2. Enable **Firebase AI Logic (Gemini API)** — no client-side `GEMINI_API_KEY` required.
3. Open **Build → App Check** → register Android app `com.aistudio.auravoice.mzkqrx`.
4. Keep `app/google-services.json` matched to `com.aistudio.auravoice.mzkqrx`.
5. No Firestore/Auth is needed; all settings, aliases, and approved memories stay encrypted on-device with Android Keystore AES-256-GCM.
