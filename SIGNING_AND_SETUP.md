# JARVIS Private Personal Edition — Setup, Voice Proxy, Signing & Firebase Guide

## 1. Existing Firebase Project (Reused)
- **Project ID:** `gen-lang-client-0958108117`
- **Package Name:** `com.aistudio.auravoice.mzkqrx`
- **Current Version:** `versionCode = 2`, `versionName = "1.1"`
- **Gemini AI:** Uses **Firebase AI Logic (`Firebase.ai`)** with App Check attestation. **Do NOT add `GEMINI_API_KEY` to `.env` or APK source code.**

## 2. Uploaded Voice Sample Audit & Neural Separation
Exact metrics are recorded in `voice-enrollment/VOICE_AUDIT_REPORT.md`:
1. **Male clip (first 20.0 s isolated):** Raw `0.0 dB` clipping eliminated via `ffmpeg` (`-2.0 dB` max, `-21.9 dB` mean, 44.1 kHz mono PCM16). Hindi *Avengers* dub — run `voice-enrollment/demucs_clean.sh` and listen carefully to verify single-speaker purity.
2. **Female clip (full 13.872 s isolated):** Raw `-31.4 dB` boosted to `-20.7 dB` mean / `-4.0 dB` max. Dual-mono (`L−R = -90.3 dB`) Urdu *Kurulus Osman* dub with continuous BGM — neural stem separation (`demucs_clean.sh`) is mandatory before cloning.

## 3. Free-First Dual-Mode Voice Proxy (`voice-proxy/`)
- **No paid subscription is mandatory.**
- **Free Self-Hosted Mode (`VOICE_BACKEND_MODE=local_open_source`):**
  - Run XTTS-v2, Chatterbox, or F5-TTS on your home PC (GPU recommended) or temporary free Google Colab session.
  - Expose `voice-proxy/` over **HTTPS** with free **Cloudflare Tunnel** (`cloudflared`) or **Tailscale Funnel** (Android blocks cleartext HTTP).
- **Optional ElevenLabs Mode (`VOICE_BACKEND_MODE=elevenlabs`):**
  - Set `ELEVENLABS_API_KEY` strictly on the server (never in APK). Note: ElevenLabs free tier has limited monthly credits.
- Both modes strictly allow **only** `ALLOWED_MALE_VOICE_ID` and `ALLOWED_FEMALE_VOICE_ID` (all other IDs return **HTTP 403**).
- Configure inside **JARVIS → Profile → I. Authorized Two-Voice Identity (Strict)** or set `VOICE_PROXY_BASE_URL` in GitHub Variables.

## 4. GitHub Actions Persistent Signing (Zero Keys Committed)
Never commit `.jks` / `.keystore` files or passwords. Add these under **GitHub Repository → Settings → Secrets and variables → Actions**:

| Secret Name | Purpose |
| :--- | :--- |
| `UPLOAD_KEYSTORE_B64` | Base64 string of your persistent `my-upload-key.jks` (`alias = upload`) |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key alias password |
| `GOOGLE_SERVICES_JSON_B64` | Optional base64-encoded `app/google-services.json` |

Optional Actions Variable:
- `VOICE_PROXY_BASE_URL` — Public HTTPS base URL of your deployed `voice-proxy/`.

### Update Compatibility & Debug Keystore Notice
- `signingConfigs.debugConfig` uses `${rootDir}/debug.keystore` (never `app/src/debug/debug.keystore`). Do not delete or alter `signingConfigs` in `app/build.gradle.kts`.
- `.github/workflows/android-build.yml` automatically generates a standard `debug.keystore` if absent during CI builds. For local builds from an exported ZIP without `debug.keystore`, run:
  `keytool -genkeypair -v -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"`
- Installing a newly built APK directly over an already-installed APK requires:
  1. Identical `applicationId` (`com.aistudio.auravoice.mzkqrx`).
  2. Strictly higher `versionCode` (currently `2`).
  3. **Exact same signing certificate** (`my-upload-key.jks` for release or same `debug.keystore` for debug; current `debug.keystore` SHA-1 `4caaa6fb1090a3774aee466cc5b661331059db86` matches `app/google-services.json`).
