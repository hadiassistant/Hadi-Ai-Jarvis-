package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

data class VoiceAudioSample(
  val normalizedLevel: Float = 0f,
  val decibels: Float = -60f,
  val waveformBands: List<Float> = List(8) { 0f },
)

/**
 * Real-time microphone amplitude analyzer using Android's AudioRecord PCM stream.
 * Computes smoothed RMS amplitude and 8 sub-band energy levels in memory without storing
 * or transmitting any audio recordings.
 */
class VoiceAmplitudeAnalyzer {
  private var captureJob: Job? = null
  private var audioRecord: AudioRecord? = null

  @SuppressLint("MissingPermission")
  fun start(
    scope: CoroutineScope,
    onSample: (VoiceAudioSample) -> Unit,
    onError: (String) -> Unit,
  ) {
    stop()

    captureJob =
      scope.launch(Dispatchers.IO) {
        val configs = listOf(16000, 44100)
        var record: AudioRecord? = null
        var chosenRate = 16000
        var chosenBuffer = 2048

        for (rate in configs) {
          val minBuf =
            AudioRecord.getMinBufferSize(
              rate,
              AudioFormat.CHANNEL_IN_MONO,
              AudioFormat.ENCODING_PCM_16BIT,
            )
          if (minBuf > 0) {
            val bufSize = maxOf(minBuf, 2048)
            val candidate =
              try {
                AudioRecord(
                  MediaRecorder.AudioSource.VOICE_RECOGNITION,
                  rate,
                  AudioFormat.CHANNEL_IN_MONO,
                  AudioFormat.ENCODING_PCM_16BIT,
                  bufSize,
                ).let {
                  if (it.state == AudioRecord.STATE_INITIALIZED) it
                  else {
                    it.release()
                    AudioRecord(
                      MediaRecorder.AudioSource.MIC,
                      rate,
                      AudioFormat.CHANNEL_IN_MONO,
                      AudioFormat.ENCODING_PCM_16BIT,
                      bufSize,
                    )
                  }
                }
              } catch (_: Throwable) {
                null
              }
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
              record = candidate
              chosenRate = rate
              chosenBuffer = bufSize
              break
            } else {
              candidate?.release()
            }
          }
        }

        if (record == null) {
          onError("Microphone hardware unavailable on this device.")
          return@launch
        }

        audioRecord = record
        val samples = ShortArray(minOf(chosenBuffer / 2, 1024).coerceAtLeast(256))
        var smoothedLevel = 0f
        var smoothedBands = FloatArray(8) { 0f }
        var adaptiveNoiseFloor = 0.012f
        var lastEmitMs = 0L
        var lastWasZero = false

        try {
          record.startRecording()
          if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            onError("Unable to start microphone audio stream.")
            stopInternal(record)
            return@launch
          }

          while (isActive) {
            val readCount = record.read(samples, 0, samples.size)
            if (readCount <= 0) continue

            // Overall RMS amplitude
            var sumSq = 0.0
            for (i in 0 until readCount) {
              val norm = samples[i] / 32768.0
              sumSq += norm * norm
            }
            val rms = sqrt(sumSq / readCount).toFloat().coerceIn(0f, 1f)

            // Gently adapt noise floor downward on quiet moments so low background hum is filtered out
            if (rms < adaptiveNoiseFloor * 1.4f) {
              adaptiveNoiseFloor = (adaptiveNoiseFloor * 0.96f + rms * 0.04f).coerceIn(0.008f, 0.038f)
            }

            // Apply noise gate & perceptual dB scaling
            val gatedRms = (rms - adaptiveNoiseFloor * 1.35f).coerceAtLeast(0f)
            val db = if (rms > 1e-5f) (20f * log10(rms)).coerceIn(-60f, 0f) else -60f

            // Map gated speech amplitude: soft ~0.2, normal ~0.55, loud ~0.95
            val rawLevel =
              if (gatedRms <= 0.001f) 0f
              else (gatedRms / 0.24f).toDouble().pow(0.62).toFloat().coerceIn(0f, 1f)

            // Fast attack, smooth decay so illumination never flickers harshly
            val coeff = if (rawLevel > smoothedLevel) 0.44f else 0.14f
            smoothedLevel = (smoothedLevel * (1f - coeff) + rawLevel * coeff).coerceIn(0f, 1f)

            // 8 sub-slice waveform bands from live buffer
            val bandSize = (readCount / 8).coerceAtLeast(1)
            val nextBands =
              List(8) { b ->
                val start = b * bandSize
                val end = minOf(start + bandSize, readCount)
                var peak = 0f
                for (j in start until end) {
                  val v = abs(samples[j] / 32768f)
                  if (v > peak) peak = v
                }
                val gatedBand = (peak - adaptiveNoiseFloor * 1.4f).coerceAtLeast(0f)
                val scaled = (gatedBand / 0.28f).toDouble().pow(0.65).toFloat().coerceIn(0f, 1f)
                val bCoeff = if (scaled > smoothedBands[b]) 0.48f else 0.18f
                smoothedBands[b] = smoothedBands[b] * (1f - bCoeff) + scaled * bCoeff
                smoothedBands[b]
              }

            val nowMs = System.currentTimeMillis()
            val outLevel = if (smoothedLevel < 0.02f) 0f else smoothedLevel
            val isZeroNow = outLevel == 0f
            if (nowMs - lastEmitMs >= 33L && !(isZeroNow && lastWasZero)) {
              lastEmitMs = nowMs
              lastWasZero = isZeroNow
              onSample(
                VoiceAudioSample(
                  normalizedLevel = outLevel,
                  decibels = db,
                  waveformBands = nextBands,
                )
              )
            }
          }
        } catch (t: SecurityException) {
          onError("Microphone permission denied.")
        } catch (_: Throwable) {
          onError("Audio analyser interrupted.")
        } finally {
          stopInternal(record)
        }
      }
  }

  fun stop() {
    captureJob?.cancel()
    captureJob = null
    audioRecord?.let { stopInternal(it) }
    audioRecord = null
  }

  private fun stopInternal(record: AudioRecord) {
    try {
      if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
        record.stop()
      }
    } catch (_: Throwable) {
    }
    try {
      record.release()
    } catch (_: Throwable) {
    }
  }
}
