# JARVIS Free-First Strict Two-Voice-Only HTTPS Backend Proxy

Zero-dependency Node.js 20+ proxy enforcing **strict two-voice-only** synthesis with **zero fallback voices** and **zero mandatory paid subscription**.

## Two Supported Modes (`VOICE_BACKEND_MODE`)

### 1. Free Self-Hosted Mode (`VOICE_BACKEND_MODE=local_open_source`)
- Points `LOCAL_TTS_SERVER_URL` to your own free open-source voice server (**XTTS-v2**, **Chatterbox**, or **F5-TTS**) running on your home PC (GPU recommended) or a temporary free Google Colab session.
- **No ElevenLabs key required.**
- Expose to your Android phone via **HTTPS** using free **Cloudflare Tunnel** (`cloudflared`) or **Tailscale Funnel** (cleartext HTTP is intentionally blocked by Android security config).
- Expected local bridge contract:
  - `POST ${LOCAL_TTS_SERVER_URL}/tts` (and optional `/tts/stream`)
  - Body: `{ "voiceId": "...", "text": "...", "language": "bn-BD", "speed": 1.0, "emotion": "warm" }`
  - Response: `audio/mpeg` or `audio/wav` bytes.

### 2. Optional ElevenLabs Mode (`VOICE_BACKEND_MODE=elevenlabs`)
- Keeps `ELEVENLABS_API_KEY` strictly server-side (never in the APK).
- Note: ElevenLabs offers a **free tier with limited monthly credits**, not unlimited free cloning/usage.
- Supports consent-gated `POST /enroll` (`/v1/voices/add`).

## Endpoints
- `GET /health` — Reports `backendMode`, `localTtsConfigured`, `providerKeyConfigured`, `maleVoiceConfigured`, `femaleVoiceConfigured` (never leaks secrets or internal URLs).
- `POST /tts/stream` — Real-time streaming audio using the exact locked `voiceId`.
- `POST /tts` — Standard audio synthesis using the exact locked `voiceId`.
- `POST /enroll` — Consent-gated ElevenLabs enrollment (`consentConfirmed: true` + `speakerAuthorizationNote >= 10 chars` required). Returns `501` in `local_open_source` mode (manage clean reference WAVs locally on your own TTS server).

## Strict Security & Voice Lock
- Outbound URL comes strictly from server env (`https://api.elevenlabs.io` or validated `LOCAL_TTS_SERVER_URL`) — prevents arbitrary URL forwarding/SSRF.
- Both modes reject any `voiceId` not matching `ALLOWED_MALE_VOICE_ID` or `ALLOWED_FEMALE_VOICE_ID` with **HTTP 403**.
- Optional `PROXY_CLIENT_TOKEN` Bearer auth checked with `crypto.timingSafeEqual`.

## Local Smoke Test
```bash
cd voice-proxy
cp .env.example .env
npm run check
npm start
curl http://localhost:8080/health
```
