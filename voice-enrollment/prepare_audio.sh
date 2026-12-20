#!/usr/bin/env bash
set -euo pipefail

# Non-destructive audio preparation for voice enrollment.
# Converts source recordings to mono 44.1kHz PCM16 WAV with cover art stripped,
# 80Hz high-pass filter, and EBU R128 loudness normalization (-18 LUFS).
# Originals are NEVER modified.
#
# NOTE: This script does NOT separate background music or multiple speakers.
# Provide clean, isolated, single-speaker, consent-verified recordings for cloning!

if [ "$#" -lt 2 ]; then
  echo "Usage: $0 <input-audio-file> <output-wav-file>"
  exit 1
fi

INPUT="$1"
OUTPUT="$2"
mkdir -p "$(dirname "$OUTPUT")"

ffmpeg -y -i "$INPUT" \
  -vn -ac 1 -ar 44100 \
  -af "highpass=f=80,loudnorm=I=-18:TP=-1.5:LRA=11" \
  -c:a pcm_s16le \
  "$OUTPUT"

echo "Prepared enrollment copy: $OUTPUT"
ffprobe -v error -show_entries format=duration,size -show_entries stream=codec_name,sample_rate,channels -of default=noprint_wrappers=1 "$OUTPUT"
