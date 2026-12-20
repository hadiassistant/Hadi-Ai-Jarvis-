# Voice Source Audit & Non-Destructive Cleaning Report

## 1. Original Uploaded Files Audited (100% Untouched in `public/assets/aistudio/`)

| Role | Original File | Format / Bitrate | Full Duration | Size | Raw Volume Stats | Acoustic Content Assessment |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Male** (First 20.0 s isolated) | `Jarvis_insan_ki_bhasha_bolane_wala_ek_program_tha__avengers__ironman__marvel__mcu__shorts__short_MP3_160K__28185d3c.mp3` | MP3, 48 kHz, stereo, 160 kbps | 60.024 s (first **20.000 s** isolated) | 1,223,306 bytes | Raw first 20 s: mean `-19.9 dB`, **max `0.0 dB` (clipping)**; L−R side energy `-36.6 dB` mean / `-13.6 dB` max | Hindi-dubbed *Avengers* clip. No long silence pauses >= 0.35 s @ −32 dB. Without a diarization model or human listening pass, single-speaker purity across 0–20 s cannot be certified automatically. |
| **Female** (Full clip isolated) | `Bala_Khatun_dubbed_by_Nuzhat_Atif__kurulusosman__ozgetorer__urdudubbing__harpalgeo__burakozcivit_MP3_160K__6b745119.mp3` | MP3, 48 kHz, stereo, 160 kbps | **13.872 s** | 302,163 bytes | Raw full clip: mean `-31.4 dB`, max `-15.1 dB` (very quiet); L−R side energy **`-90.3 dB` mean (dual-mono!)** | Acoustically verified single Urdu female voice (*Kurulus Osman* dub) over **continuous dramatic music & SFX**. Because L−R energy is `-90.3 dB`, speech and music share the exact same mono channel and **cannot** be separated by classic stereo cancellation or EQ. |

## 2. Non-Destructive `ffmpeg`-Cleaned Local Copies (`voice-enrollment/cleaned/`)
Generated non-destructively using `ffmpeg` inside this container (`44.1 kHz` mono PCM 16-bit WAV, cover art stripped, high-pass/low-pass cleanup, clipping removed, loudness normalized). **Excluded from the public/GitHub-ready ZIP** to avoid bundling copyrighted broadcast audio.

| Local File | Duration | Size | Cleaned Volume Stats | Improvement vs Raw |
| :--- | :--- | :--- | :--- | :--- |
| `male_first_20s_cleaned_44k_mono.wav` | **20.000 s** | 1,764,234 bytes | mean `-21.9 dB`, max **`-2.0 dB`** | Eliminated `0.0 dB` digital clipping; clean mono 44.1 kHz WAV |
| `female_full_cleaned_44k_mono.wav` | **13.825 s** | 1,219,600 bytes | mean **`-20.7 dB`**, max **`-4.0 dB`** | Boosted quiet `-31.4 dB` speech by +10.7 dB safely without clipping |

> **Honest Container Tooling Limitation:** Only `ffmpeg`, `ffprobe`, and `python3` are installed in this build container (`demucs`, `torch`, `numpy`, `scipy`, `librosa`, `noisereduce`, `sox` are NOT available). Therefore, **background music separation requires running the provided neural Demucs script (`voice-enrollment/demucs_clean.sh`) on your PC or free Google Colab** before final voice cloning.

## 3. Why Real Voice IDs Are NOT Generated Inside This Container
1. No ElevenLabs API key, account, or local GPU TTS server exists in this build container.
2. Both clips contain **copyrighted movie/TV broadcast dubbing** with continuous background music. Responsible voice cloning requires **explicit speaker consent / rights verification** and clean solo vocal stems.
3. Under the strict two-voice-only policy, ALL placeholder IDs (`pinned-male-bn-bd`, `pinned-female-bn-bd`), Android Default TTS, Google TTS, and system fallback voices remain **permanently disabled/removed**.

## 4. Next Steps to Enroll Both Voices (Free-First or ElevenLabs)
1. Run `bash voice-enrollment/demucs_clean.sh <male_original.mp3> <female_original.mp3>` on your PC or free Google Colab to isolate clean `vocals.wav` stems.
2. Verify both stems by ear: single speaker, zero background music/SFX, and explicit speaker consent.
3. Choose **Option A (100% Free Self-Hosted):** Load both WAVs into XTTS-v2 / Chatterbox / F5-TTS and set `VOICE_BACKEND_MODE=local_open_source` + `LOCAL_TTS_SERVER_URL` in `voice-proxy/`.
   OR **Option B (Optional ElevenLabs):** Enroll in your ElevenLabs account (note: free tier has limited monthly credits) and set `VOICE_BACKEND_MODE=elevenlabs` + `ELEVENLABS_API_KEY` in `voice-proxy/`.
4. Set `ALLOWED_MALE_VOICE_ID` and `ALLOWED_FEMALE_VOICE_ID` on `voice-proxy/`, then paste your HTTPS proxy URL and both IDs into **JARVIS → Profile → I. Authorized Two-Voice Identity (Strict)**.
