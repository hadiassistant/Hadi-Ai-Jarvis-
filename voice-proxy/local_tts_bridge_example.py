#!/usr/bin/env python3
"""
Optional reference local HTTP bridge for JARVIS `voice-proxy/server.js`
when running with `VOICE_BACKEND_MODE=local_open_source`.

Supports pluggable open-source voice cloning backends (no paid API required):
  - Coqui XTTS-v2 (speaker_wav cloning)
  - F5-TTS (reference WAV + ref_text cloning, including Bengali-finetuned checkpoints)
  - Chatterbox (multilingual cloning)

Run on your PC (GPU recommended) or free Google Colab session:
  pip install fastapi uvicorn TTS soundfile
  export LOCAL_MALE_WAV="/path/to/male_clean_vocals.wav"
  export LOCAL_FEMALE_WAV="/path/to/female_clean_vocals.wav"
  export ALLOWED_MALE_VOICE_ID="jarvis_male_local_01"
  export ALLOWED_FEMALE_VOICE_ID="jarvis_female_local_01"
  uvicorn local_tts_bridge_example:app --host 127.0.0.1 --port 5002

Strict two-voice-only policy:
  - Rejects any voiceId not mapped to LOCAL_MALE_WAV or LOCAL_FEMALE_WAV (HTTP 403).
  - Never falls back to system/default voices.
"""

import io
import os
from typing import Dict

from fastapi import FastAPI, HTTPException
from fastapi.responses import Response
from pydantic import BaseModel, Field

app = FastAPI(title="JARVIS Local Open-Source Voice Bridge")

VOICE_MAP: Dict[str, str] = {}
if os.getenv("ALLOWED_MALE_VOICE_ID") and os.getenv("LOCAL_MALE_WAV"):
    VOICE_MAP[os.environ["ALLOWED_MALE_VOICE_ID"].strip()] = os.environ["LOCAL_MALE_WAV"].strip()
if os.getenv("ALLOWED_FEMALE_VOICE_ID") and os.getenv("LOCAL_FEMALE_WAV"):
    VOICE_MAP[os.environ["ALLOWED_FEMALE_VOICE_ID"].strip()] = os.environ["LOCAL_FEMALE_WAV"].strip()

ENGINE_NAME = os.getenv("LOCAL_TTS_ENGINE", "xtts_v2").strip().lower()
_model = None


class TtsRequest(BaseModel):
    voiceId: str = Field(..., min_length=8, max_length=64)
    text: str = Field(..., min_length=1, max_length=2500)
    language: str = Field(default="bn-BD", max_length=16)
    speed: float = Field(default=1.0, ge=0.7, le=1.2)
    emotion: str = Field(default="warm", max_length=32)


def get_xtts_model():
    global _model
    if _model is None:
        from TTS.api import TTS  # noqa: PLC0415
        import torch  # noqa: PLC0415

        device = "cuda" if torch.cuda.is_available() else "cpu"
        _model = TTS("tts_models/multilingual/multi-dataset/xtts_v2").to(device)
    return _model


@app.get("/health")
def health():
    return {
        "ok": True,
        "engine": ENGINE_NAME,
        "mappedVoices": len(VOICE_MAP),
        "strictTwoVoiceOnly": True,
    }


@app.post("/tts")
def synthesize(req: TtsRequest):
    ref_wav = VOICE_MAP.get(req.voiceId.strip())
    if not ref_wav or not os.path.isfile(ref_wav):
        raise HTTPException(
            status_code=403,
            detail="Rejected: voiceId does not match either owner-authorized clean WAV reference.",
        )

    if ENGINE_NAME != "xtts_v2":
        raise HTTPException(
            status_code=501,
            detail=f"Adapt synthesize() for '{ENGINE_NAME}' (e.g., F5-TTS or Chatterbox) on your host machine.",
        )

    import soundfile as sf  # noqa: PLC0415

    req_lang = req.language.lower()
    if req_lang.startswith("en"):
        lang_code = "en"
    elif req_lang.startswith("bn"):
        # Note: Base XTTS-v2 has limited native Bengali ('bn') support.
        # For native Bengali cloning quality, swap in a Bengali-finetuned F5-TTS checkpoint
        # or verified multilingual Chatterbox release.
        lang_code = os.getenv("XTTS_BN_LANG_CODE", "bn")
    else:
        lang_code = "hi"

    tts = get_xtts_model()
    wav = tts.tts(
        text=req.text,
        speaker_wav=ref_wav,
        language=lang_code,
        speed=req.speed,
    )
    buf = io.BytesIO()
    sf.write(buf, wav, samplerate=24000, format="WAV")
    return Response(content=buf.getvalue(), media_type="audio/wav")
