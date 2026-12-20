package com.example.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Pure on-device Voice Activity Detector (VAD) & adaptive noise-floor engine.
 * Runs 100% locally on the phone — NO audio is ever uploaded to the cloud during standby.
 *
 * Enforces:
 * - Single active AudioRecord session via [AtomicBoolean] lock.
 * - Echo suppression guard + acoustic tail when JARVIS is speaking.
 * - Honest hardware failure reporting (never fakes active listening).
 */
class LocalAudioWakeEngine(
  private val context: Context,
) {
  private val running = AtomicBoolean(false)
  private val sessionCounter = AtomicLong(0L)
  @Volatile private var activeSessionId: Long = 0L
  @Volatile private var pausedForEcho: Boolean = false
  @Volatile private var suppressUntilEpochMs: Long = 0L
  private var captureJob: Job? = null
  @Volatile private var audioRecord: AudioRecord? = null

  private var noiseFloorRms = 180.0
  private var consecutiveSpeechMs = 0L

  val isHardwareCapturing: Boolean
    get() = running.get() && !pausedForEcho && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING

  fun setAssistantSpeaking(speaking: Boolean) {
    if (speaking) {
      pausedForEcho = true
      consecutiveSpeechMs = 0L
    } else {
      pausedForEcho = false
      // Acoustic tail suppression prevents speaker reverb from self-triggering a command
      suppressUntilEpochMs = System.currentTimeMillis() + ECHO_TAIL_SUPPRESSION_MS
      consecutiveSpeechMs = 0L
    }
  }

  fun start(
    scope: CoroutineScope,
    onHardwareStateChanged: (active: Boolean) -> Unit,
    onLevel: (normalized: Float, decibels: Float) -> Unit,
    onSpeechDetected: () -> Unit,
    onHardwareError: (String) -> Unit,
  ): Boolean {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
      PackageManager.PERMISSION_GRANTED
    ) {
      onHardwareStateChanged(false)
      onHardwareError("RECORD_AUDIO permission granted নয় — Always Listening চালু করা যায়নি।")
      return false
    }
    if (!running.compareAndSet(false, true)) {
      return true
    }
    val mySession = sessionCounter.incrementAndGet()
    activeSessionId = mySession

    val minBuf =
      AudioRecord.getMinBufferSize(
        SAMPLE_RATE_HZ,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      )
    if (minBuf <= 0) {
      running.set(false)
      onHardwareStateChanged(false)
      onHardwareError("AudioRecord buffer initialization failed on this device.")
      return false
    }

    val recorder =
      try {
        AudioRecord(
          MediaRecorder.AudioSource.VOICE_RECOGNITION,
          SAMPLE_RATE_HZ,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          (minBuf * 2).coerceAtLeast(FRAME_SAMPLES * 4),
        )
      } catch (e: SecurityException) {
        running.set(false)
        onHardwareStateChanged(false)
        onHardwareError("মাইক্রোফোন অ্যাক্সেস প্রত্যাখ্যাত হয়েছে।")
        return false
      } catch (e: Throwable) {
        running.set(false)
        onHardwareStateChanged(false)
        onHardwareError(e.localizedMessage ?: "AudioRecord তৈরি করা যায়নি।")
        return false
      }

    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
      recorder.release()
      running.set(false)
      onHardwareStateChanged(false)
      onHardwareError("ডিভাইস মাইক্রোফোন অন্য অ্যাপ ব্যবহার করছে বা প্রস্তুত নয়।")
      return false
    }

    audioRecord = recorder
    consecutiveSpeechMs = 0L

    captureJob =
      scope.launch(Dispatchers.IO) {
        val pcmBuffer = ShortArray(FRAME_SAMPLES)
        var endedBySpeechHandoff = false
        try {
          if (activeSessionId != mySession) return@launch
          recorder.startRecording()
          if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            throw IllegalStateException("AudioRecord did not enter RECORDING state.")
          }
          if (activeSessionId != mySession) return@launch
          onHardwareStateChanged(true)

          var consecutiveReadErrors = 0
          while (isActive && running.get() && activeSessionId == mySession) {
            val read = recorder.read(pcmBuffer, 0, pcmBuffer.size)
            if (read < 0) {
              consecutiveReadErrors++
              if (consecutiveReadErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                throw IllegalStateException("AudioRecord read error ($read) — microphone disconnected or revoked.")
              }
              continue
            }
            if (read == 0) continue
            consecutiveReadErrors = 0

            val frame = analyzePcmFrame(pcmBuffer, read)
            onLevel(frame.normalizedLevel, frame.decibels)

            val now = System.currentTimeMillis()
            if (pausedForEcho || now < suppressUntilEpochMs) {
              consecutiveSpeechMs = 0L
              continue
            }

            // Adaptive ambient noise floor updates slowly when audio is quiet
            if (frame.rms < noiseFloorRms * 1.45) {
              noiseFloorRms = (noiseFloorRms * 0.94 + frame.rms * 0.06).coerceIn(110.0, 2200.0)
            }

            val dynamicThreshold = (noiseFloorRms * SPEECH_TO_NOISE_RATIO).coerceAtLeast(MIN_SPEECH_RMS)
            val frameMs = (read * 1000L) / SAMPLE_RATE_HZ

            if (isSpeechLikeFrame(frame, dynamicThreshold)) {
              consecutiveSpeechMs += frameMs
              if (consecutiveSpeechMs >= TRIGGER_HOLD_MS) {
                consecutiveSpeechMs = 0L
                endedBySpeechHandoff = true
                // Release AudioRecord BEFORE notifying SpeechRecognizer (strict single-session lock!)
                stopInternal(expectedSessionId = mySession)
                onHardwareStateChanged(false)
                onSpeechDetected()
                return@launch
              }
            } else {
              consecutiveSpeechMs = (consecutiveSpeechMs - frameMs / 2).coerceAtLeast(0L)
            }
          }
        } catch (e: Throwable) {
          if (running.get() && activeSessionId == mySession) {
            onHardwareError(e.localizedMessage ?: "মাইক্রোফোন লুপে ত্রুটি হয়েছে।")
          }
        } finally {
          if (!endedBySpeechHandoff && activeSessionId == mySession) {
            stopInternal(expectedSessionId = mySession)
            onHardwareStateChanged(false)
          }
        }
      }
    return true
  }

  fun stop() {
    val prevSession = activeSessionId
    activeSessionId = sessionCounter.incrementAndGet()
    val job = captureJob
    captureJob = null
    stopInternal(expectedSessionId = prevSession, force = true)
    job?.cancel()
  }

  private fun stopInternal(expectedSessionId: Long, force: Boolean = false) {
    if (!force && activeSessionId != expectedSessionId) return
    running.set(false)
    val rec = audioRecord
    audioRecord = null
    if (rec != null) {
      try {
        if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
          rec.stop()
        }
      } catch (_: Throwable) {
      }
      try {
        rec.release()
      } catch (_: Throwable) {
      }
    }
  }

  companion object {
    private const val SAMPLE_RATE_HZ = 16_000
    private const val FRAME_SAMPLES = 1024 // ~64ms per analysis window
    private const val TRIGGER_HOLD_MS = 260L
    private const val ECHO_TAIL_SUPPRESSION_MS = 420L
    private const val SPEECH_TO_NOISE_RATIO = 2.65
    private const val MIN_SPEECH_RMS = 650.0
    private const val MAX_CONSECUTIVE_READ_ERRORS = 5

    data class FrameMetrics(
      val rms: Double,
      val zeroCrossingRate: Double,
      val normalizedLevel: Float,
      val decibels: Float,
    )

    fun analyzePcmFrame(samples: ShortArray, count: Int): FrameMetrics {
      if (count <= 0) return FrameMetrics(0.0, 0.0, 0f, -60f)
      var sumSq = 0.0
      var zeroCrossings = 0
      var prev = samples[0].toInt()
      for (i in 0 until count) {
        val v = samples[i].toInt()
        sumSq += v.toDouble() * v.toDouble()
        if ((v >= 0 && prev < 0) || (v < 0 && prev >= 0)) zeroCrossings++
        prev = v
      }
      val rms = sqrt(sumSq / count)
      val zcr = zeroCrossings.toDouble() / count
      val db = if (rms > 1.0) (20.0 * log10(rms / 32767.0)).toFloat().coerceIn(-60f, 0f) else -60f
      val normalized = ((db + 55f) / 48f).coerceIn(0f, 1f)
      return FrameMetrics(rms = rms, zeroCrossingRate = zcr, normalizedLevel = normalized, decibels = db)
    }

    /**
     * Distinguishes human speech energy from DC thumps or steady hiss.
     */
    fun isSpeechLikeFrame(metrics: FrameMetrics, thresholdRms: Double): Boolean {
      if (metrics.rms < thresholdRms) return false
      // Typical voiced/unvoiced speech ZCR at 16kHz lies comfortably in 0.02..0.38
      return abs(metrics.zeroCrossingRate) in 0.02..0.42
    }
  }
}
