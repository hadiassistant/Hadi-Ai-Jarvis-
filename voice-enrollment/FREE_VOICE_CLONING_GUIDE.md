# Free-First Open-Source Voice Cloning Comparison & Setup Guide

JARVIS enforces **Strict Two-Voice-Only** output with **zero mandatory paid subscription**. Below is an honest technical evaluation of leading open-source voice cloning models plus ElevenLabs (optional).

> **Legal & Consent Requirement:** Obtain explicit rights/consent from the real speaker before cloning any voice. Both uploaded movie/TV dub clips contain copyrighted broadcast material and continuous background music.

---

## Full Model Evaluation Matrix

| Model | Bengali (`bn-BD`) Support | Voice Cloning Quality | Speaker Similarity | Naturalness | Emotion Control | Streaming Support | Android Compatibility | Recommended Hardware | License / Use |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **F5-TTS** *(with Bengali fine-tuned checkpoint)* | **Best free option for Bengali** when paired with a BN checkpoint (base model is EN/ZH) | Very Good (8–15 s clean WAV) | High | Very Natural | Moderate (follows reference tone/style) | Chunked HTTP | Via `voice-proxy/` HTTPS (too heavy on-device) | GPU: 4–6 GB VRAM, 12–16 GB RAM (CPU: slow) | **MIT License** (personal & commercial OK; verify individual HF checkpoint licenses) |
| **Coqui XTTS-v2** | Limited native `bn` in base release (strong EN/HI/UR; test BN pronunciation carefully) | Good (6–30 s clean WAV) | High | High | Moderate | True low-latency chunk streaming | Via `voice-proxy/` HTTPS | GPU: 6–8 GB VRAM, 16 GB RAM (CPU: very slow) | **Coqui Public Model License (CPML)** (non-commercial free; commercial requires license) |
| **Chatterbox (Resemble AI)** | Verify multilingual release language list before choosing | Very Good (10–30 s clean WAV) | High | Very Natural | **Strong** (exaggeration/cfg emotion tuning) | Chunked HTTP | Via `voice-proxy/` HTTPS | GPU: 6–8 GB+ VRAM, 16 GB RAM | **MIT License** (verify model card updates) |
| **ElevenLabs** *(Optional Cloud)* | Verify `bn-BD` prosody directly on your account (`eleven_multilingual_v2` / newer models) | **Excellent** | Very High | **Closest to ChatGPT Voice** | **Strong** (stability/style/speed tuning) | **True real-time MP3 streaming** | Via `voice-proxy/` HTTPS | Zero local GPU needed | **Proprietary** — Free tier has **limited monthly credits** (NOT unlimited free) |

### Honest Recommendation
- **For 100% Free Bengali Cloning:** Test **F5-TTS with a verified Bengali fine-tuned checkpoint** (best Bengali fidelity at zero licensing cost) running on your PC (NVIDIA GPU) or temporary free Google Colab session.
- **For Best Emotion + Prosody on Free GPU:** Evaluate **Chatterbox Multilingual** if Bengali is covered cleanly on your target checkpoint.
- **If You Have No GPU / PC Server:** No open-source neural cloning model runs in real time on a typical Android phone CPU yet. Either use **Google Colab Free Tier** for testing (not 24/7 hosting) OR an optional **ElevenLabs** account (free tier has limited monthly credits).

---

## Option A — 100% Free Self-Hosted Setup (`VOICE_BACKEND_MODE=local_open_source`)

1. Clean both voice samples on PC / Colab using **Demucs**:
   ```bash
   bash voice-enrollment/demucs_clean.sh <male_original.mp3> <female_original.mp3>
   ```
2. Verify **by ear**: single speaker only, zero music/noise, explicit consent.
3. Run `voice-proxy/local_tts_bridge_example.py` on port `5002`:
   ```bash
   pip install fastapi uvicorn TTS soundfile
   export LOCAL_MALE_WAV="/path/to/male_first_20s_vocals_44k_mono.wav"
   export LOCAL_FEMALE_WAV="/path/to/female_full_vocals_44k_mono.wav"
   export ALLOWED_MALE_VOICE_ID="jarvis_male_local_01"
   export ALLOWED_FEMALE_VOICE_ID="jarvis_female_local_01"
   uvicorn local_tts_bridge_example:app --host 127.0.0.1 --port 5002
   ```
4. Configure `voice-proxy/.env`:
   ```env
   VOICE_BACKEND_MODE=local_open_source
   LOCAL_TTS_SERVER_URL=http://127.0.0.1:5002
   ALLOWED_MALE_VOICE_ID=jarvis_male_local_01
   ALLOWED_FEMALE_VOICE_ID=jarvis_female_local_01
   PROXY_CLIENT_TOKEN=<strong-random-token>
   ```
5. Expose `voice-proxy/` over **HTTPS** using free **Cloudflare Tunnel** (`cloudflared tunnel --url http://localhost:8080`) or **Tailscale Funnel** (Android blocks cleartext `http://`).
6. Enter the `https://...` URL and exact IDs in **JARVIS → Profile → I. Authorized Two-Voice Identity (Strict)**.
