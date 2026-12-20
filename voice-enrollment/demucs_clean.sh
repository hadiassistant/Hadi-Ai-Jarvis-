#!/usr/bin/env bash
set -euo pipefail

# Neural vocal isolation script (Demucs) for owner's clean voice preparation.
# Run this on a PC (CPU or NVIDIA GPU) OR free Google Colab notebook.
# Original source audio files are NEVER modified or deleted.
#
# Requirements (install once):
#   python3 -m pip install --upgrade demucs torch torchaudio
#   ffmpeg must be installed on PATH.
#
# Usage:
#   bash voice-enrollment/demucs_clean.sh <male_source.mp3> <female_source.mp3> [out_dir]
#
# NOTE: Even after vocal isolation, you MUST confirm single-speaker audio
# and obtain explicit speaker consent/rights before cloning any voice.

if [ "$#" -lt 2 ]; then
  echo "Usage: $0 <male_source.mp3> <female_source.mp3> [out_dir]"
  exit 1
fi

MALE_SRC="$1"
FEMALE_SRC="$2"
OUT_DIR="${3:-voice-enrollment/neural_cleaned}"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

mkdir -p "$OUT_DIR"

echo "[1/4] Trimming Male clip to first 20.0s (non-destructive copy)..."
ffmpeg -y -i "$MALE_SRC" -t 20 -vn -c:a pcm_s16le "$TMP_DIR/male_first_20s.wav"

echo "[2/4] Copying Female full clip (non-destructive copy)..."
ffmpeg -y -i "$FEMALE_SRC" -vn -c:a pcm_s16le "$TMP_DIR/female_full.wav"

echo "[3/4] Running Demucs (htdemucs, two-stems=vocals)..."
demucs --two-stems=vocals -n htdemucs -o "$TMP_DIR/separated" "$TMP_DIR/male_first_20s.wav"
demucs --two-stems=vocals -n htdemucs -o "$TMP_DIR/separated" "$TMP_DIR/female_full.wav"

echo "[4/4] Final mono 44.1kHz PCM16 mastering (-18 LUFS, 85Hz high-pass, no clipping)..."
ffmpeg -y -i "$TMP_DIR/separated/htdemucs/male_first_20s/vocals.wav" \
  -ac 1 -ar 44100 \
  -af "highpass=f=85,lowpass=f=12000,loudnorm=I=-18:TP=-1.5:LRA=11" \
  -c:a pcm_s16le "$OUT_DIR/male_first_20s_vocals_44k_mono.wav"

ffmpeg -y -i "$TMP_DIR/separated/htdemucs/female_full/vocals.wav" \
  -ac 1 -ar 44100 \
  -af "highpass=f=85,lowpass=f=12000,loudnorm=I=-18:TP=-1.5:LRA=11" \
  -c:a pcm_s16le "$OUT_DIR/female_full_vocals_44k_mono.wav"

echo "Done! Inspect both WAVs by ear to verify zero BGM, zero reverb, and single speaker:"
ls -lh "$OUT_DIR"
