package com.example.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.example.audio.CapturedPcmUtterance
import com.example.audio.PcmPreRollUtteranceAssembler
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
 * Continuous single-owner on-device AudioRecord capture engine with a local RAM pre-roll ring
 * buffer ([PcmPreRollUtteranceAssembler]).
 *
 * Guarantees:
 * - Runs 100% locally in RAM during standby — NO audio is ever uploaded to the cloud until a real
 *   spoken utterance finishes.
 * - Preserves the initial ~1000ms of audio captured BEFORE VAD crossed threshold so the opening
 *   syllables of every command ("JARVIS", "YouTube খোলো", "Open YouTube") are NEVER clipped.
 * - NEVER tears down or recreates AudioRecord when speech begins or ends — single continuous
 *   capture session eliminates handoff gaps and Android SpeechRecognizer beep loops.
 * - Echo suppression guard + acoustic tail clears the pre-roll buffer while JARVIS speaks.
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

  private val assemblerLock = Any()
  private val utteranceAssembler =
    PcmPreRollUtteranceAssembler(
      sampleRateHz = SAMPLE_RATE_HZ,
      preRollMs = PRE_ROLL_MS,
      triggerHoldMs = TRIGGER_HOLD_MS,
      endSilenceMs = END_SILENCE_MS,
      maxUtteranceMs = MAX_UTTERANCE_MS,
      minVoicedMs = MIN_VOICED_MS,
    )

  private var noiseFloorRms = 120.0
  @Volatile private var activeAudioSource: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION
  @Volatile private var audioSourceLabel: String = "VOICE_RECOGNITION"
  @Volatile private var micFallbackAttempted: Boolean = false

  @Volatile private var lastHealthPublishMs: Long = 0L
  @Volatile var lastCaptureHealth: CaptureHealthSnapshot = CaptureHealthSnapshot()
    private set

  val isHardwareCapturing: Boolean
    get() = running.get() && !pausedForEcho && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING

  fun setAssistantSpeaking(speaking: Boolean) {
    if (speaking) {
      pausedForEcho = true
      synchronized(assemblerLock) {
        utteranceAssembler.reset()
      }
    } else {
      pausedForEcho = false
      // Acoustic tail suppression prevents speaker reverb from entering pre-roll or self-triggering
      suppressUntilEpochMs = System.currentTimeMillis() + ECHO_TAIL_SUPPRESSION_MS
      synchronized(assemblerLock) {
        utteranceAssembler.reset()
      }
    }
  }

  fun start(
    scope: CoroutineScope,
    onHardwareStateChanged: (active: Boolean) -> Unit,
    onLevel: (normalized: Float, decibels: Float) -> Unit,
    onUtteranceCaptured: (CapturedPcmUtterance) -> Unit,
    onHardwareError: (String) -> Unit,
  ): Boolean {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
      PackageManager.PERMISSION_GRANTED
    ) {
      val err = "RECORD_AUDIO permission granted নয় — Always Listening চালু করা যায়নি।"
      publishHealth(
        CaptureHealthSnapshot(
          isCapturing = false,
          permissionGranted = false,
          lastError = "RECORD_AUDIO_DENIED",
        )
      )
      VoicePipelineDiagnostics.record(VoicePipelineState.VOICE_PIPELINE_ERROR, "MIC_PERMISSION_DENIED")
      onHardwareStateChanged(false)
      onHardwareError(err)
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
      publishHealth(
        CaptureHealthSnapshot(
          isCapturing = false,
          minBufferBytes = minBuf,
          permissionGranted = true,
          lastError = "INVALID_MIN_BUFFER_$minBuf",
        )
      )
      VoicePipelineDiagnostics.record(VoicePipelineState.VOICE_PIPELINE_ERROR, "AudioRecord invalid minBuf=$minBuf")
      onHardwareStateChanged(false)
      onHardwareError("AudioRecord buffer initialization failed on this device.")
      return false
    }

    val allocatedBufBytes = (minBuf * 2).coerceAtLeast(FRAME_SAMPLES * 4)
    val preferredSource = activeAudioSource
    val preferredLabel = if (preferredSource == MediaRecorder.AudioSource.MIC) "MIC" else "VOICE_RECOGNITION"
    audioSourceLabel = preferredLabel
    val recorder =
      try {
        AudioRecord(
          preferredSource,
          SAMPLE_RATE_HZ,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          allocatedBufBytes,
        )
      } catch (e: SecurityException) {
        running.set(false)
        publishHealth(
          CaptureHealthSnapshot(
            isCapturing = false,
            audioSourceLabel = preferredLabel,
            minBufferBytes = minBuf,
            allocatedBufferBytes = allocatedBufBytes,
            permissionGranted = false,
            lastError = "SECURITY_EXCEPTION",
          )
        )
        VoicePipelineDiagnostics.record(VoicePipelineState.VOICE_PIPELINE_ERROR, "AudioRecord SecurityException")
        onHardwareStateChanged(false)
        onHardwareError("মাইক্রোফোন অ্যাক্সেস প্রত্যাখ্যাত হয়েছে।")
        return false
      } catch (e: Throwable) {
        running.set(false)
        publishHealth(
          CaptureHealthSnapshot(
            isCapturing = false,
            audioSourceLabel = preferredLabel,
            minBufferBytes = minBuf,
            allocatedBufferBytes = allocatedBufBytes,
            permissionGranted = true,
            lastError = e.localizedMessage ?: "AUDIO_RECORD_INIT_FAILED",
          )
        )
        VoicePipelineDiagnostics.record(
          VoicePipelineState.VOICE_PIPELINE_ERROR,
          "AudioRecord init failed ($preferredLabel): ${e.localizedMessage ?: e.javaClass.simpleName}",
        )
        onHardwareStateChanged(false)
        onHardwareError(e.localizedMessage ?: "AudioRecord তৈরি করা যায়নি।")
        return false
      }

    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
      recorder.release()
      running.set(false)
      publishHealth(
        CaptureHealthSnapshot(
          isCapturing = false,
          audioSourceLabel = preferredLabel,
          minBufferBytes = minBuf,
          allocatedBufferBytes = allocatedBufBytes,
          permissionGranted = true,
          lastError = "STATE_UNINITIALIZED",
        )
      )
      VoicePipelineDiagnostics.record(
        VoicePipelineState.VOICE_PIPELINE_ERROR,
        "AudioRecord STATE_UNINITIALIZED ($preferredLabel)",
      )
      onHardwareStateChanged(false)
      onHardwareError("ডিভাইস মাইক্রোফোন অন্য অ্যাপ ব্যবহার করছে বা প্রস্তুত নয়।")
      return false
    }

    audioRecord = recorder
    synchronized(assemblerLock) {
      utteranceAssembler.reset()
    }

    captureJob =
      scope.launch(Dispatchers.IO) {
        val pcmBuffer = ShortArray(FRAME_SAMPLES)
        var framesRead = 0L
        var totalSamplesRead = 0L
        var zeroReads = 0L
        var readErrors = 0L
        var consecutiveSilentFrames = 0L
        var consecutiveDigitalZeroFrames = 0L
        var silenceStartMs = System.currentTimeMillis()
        var consecutiveReadErrors = 0
        try {
          if (activeSessionId != mySession) return@launch
          recorder.startRecording()
          if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            throw IllegalStateException("AudioRecord did not enter RECORDING state.")
          }
          if (activeSessionId != mySession) return@launch
          publishHealth(
            CaptureHealthSnapshot(
              isCapturing = true,
              audioSourceLabel = preferredLabel,
              sampleRateHz = SAMPLE_RATE_HZ,
              channelLabel = "MONO",
              formatLabel = "PCM_16BIT",
              minBufferBytes = minBuf,
              allocatedBufferBytes = allocatedBufBytes,
              permissionGranted = true,
            )
          )
          VoicePipelineDiagnostics.record(
            VoicePipelineState.MIC_CAPTURE_ACTIVE,
            "${SAMPLE_RATE_HZ}Hz MONO PCM_16BIT src=$preferredLabel buf=${allocatedBufBytes}B",
          )
          onHardwareStateChanged(true)

          while (isActive && running.get() && activeSessionId == mySession) {
            val read = recorder.read(pcmBuffer, 0, pcmBuffer.size)
            if (read < 0) {
              readErrors++
              consecutiveReadErrors++
              publishHealthThrottled(
                CaptureHealthSnapshot(
                  isCapturing = false,
                  audioSourceLabel = preferredLabel,
                  sampleRateHz = SAMPLE_RATE_HZ,
                  channelLabel = "MONO",
                  formatLabel = "PCM_16BIT",
                  minBufferBytes = minBuf,
                  allocatedBufferBytes = allocatedBufBytes,
                  framesRead = framesRead,
                  totalSamplesRead = totalSamplesRead,
                  zeroLengthReadCount = zeroReads,
                  readErrorCount = readErrors,
                  permissionGranted = true,
                  lastError = "READ_ERROR_$read",
                )
              )
              if (consecutiveReadErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                throw IllegalStateException("AudioRecord read error ($read) — microphone disconnected or revoked.")
              }
              continue
            }
            if (read == 0) {
              zeroReads++
              if (zeroReads % 20L == 0L) {
                publishHealthThrottled(
                  CaptureHealthSnapshot(
                    isCapturing = true,
                    audioSourceLabel = preferredLabel,
                    sampleRateHz = SAMPLE_RATE_HZ,
                    channelLabel = "MONO",
                    formatLabel = "PCM_16BIT",
                    minBufferBytes = minBuf,
                    allocatedBufferBytes = allocatedBufBytes,
                    framesRead = framesRead,
                    totalSamplesRead = totalSamplesRead,
                    zeroLengthReadCount = zeroReads,
                    readErrorCount = readErrors,
                    silentInputDetected = true,
                    permissionGranted = true,
                    lastError = "ZERO_LENGTH_BUFFERS",
                  )
                )
              }
              continue
            }
            consecutiveReadErrors = 0
            framesRead++
            totalSamplesRead += read

            val frame = analyzePcmFrame(pcmBuffer, read)
            val now = System.currentTimeMillis()
            if (frame.peakAmplitude == 0) {
              consecutiveDigitalZeroFrames++
            } else {
              consecutiveDigitalZeroFrames = 0L
            }

            if (frame.rms < SILENT_FRAME_RMS) {
              consecutiveSilentFrames++
            } else {
              consecutiveSilentFrames = 0L
              silenceStartMs = now
            }
            val silenceDurationMs = (now - silenceStartMs).coerceAtLeast(0L)
            val silentDetected = consecutiveSilentFrames >= SILENT_FRAMES_THRESHOLD

            // Adaptive ambient noise floor updates smoothly when audio is quiet and idle
            val inIdleStandby =
              synchronized(assemblerLock) {
                utteranceAssembler.state == PcmPreRollUtteranceAssembler.State.IDLE_PRE_ROLL
              }
            if (inIdleStandby && !pausedForEcho && frame.rms < noiseFloorRms * 1.45) {
              noiseFloorRms = (noiseFloorRms * 0.94 + frame.rms * 0.06).coerceIn(60.0, 2000.0)
            }
            val dynamicThreshold = (noiseFloorRms * SPEECH_TO_NOISE_RATIO).coerceAtLeast(MIN_SPEECH_RMS)

            publishHealthThrottled(
              CaptureHealthSnapshot(
                isCapturing = true,
                audioSourceLabel = preferredLabel,
                sampleRateHz = SAMPLE_RATE_HZ,
                channelLabel = "MONO",
                formatLabel = "PCM_16BIT",
                minBufferBytes = minBuf,
                allocatedBufferBytes = allocatedBufBytes,
                framesRead = framesRead,
                totalSamplesRead = totalSamplesRead,
                zeroLengthReadCount = zeroReads,
                readErrorCount = readErrors,
                lastRms = frame.rms,
                lastPeakAmplitude = frame.peakAmplitude,
                lastDb = frame.decibels,
                silenceDurationMs = silenceDurationMs,
                activeVadThresholdRms = dynamicThreshold,
                silentInputDetected = silentDetected,
                permissionGranted = true,
                lastError =
                  if (consecutiveDigitalZeroFrames >= DIGITAL_ZERO_WARNING_FRAMES) {
                    "DIGITAL_ZERO_PCM (check OS mic mute or privacy toggle)"
                  } else null,
              )
            )
            onLevel(frame.normalizedLevel, frame.decibels)

            // Some Android devices return pure digital zeros on VOICE_RECOGNITION; switch once to AudioSource.MIC.
            if (!micFallbackAttempted &&
              activeAudioSource == MediaRecorder.AudioSource.VOICE_RECOGNITION &&
              consecutiveDigitalZeroFrames >= DIGITAL_ZERO_FALLBACK_FRAMES
            ) {
              micFallbackAttempted = true
              activeAudioSource = MediaRecorder.AudioSource.MIC
              audioSourceLabel = "MIC"
              VoicePipelineDiagnostics.record(
                VoicePipelineState.VOICE_PIPELINE_ERROR,
                "VOICE_RECOGNITION returned pure zeros (${consecutiveDigitalZeroFrames} frames); switching to MIC source.",
              )
              throw IllegalStateException("Pure digital silence on VOICE_RECOGNITION — retrying with AudioSource.MIC")
            }

            if (pausedForEcho || now < suppressUntilEpochMs) {
              synchronized(assemblerLock) {
                utteranceAssembler.reset()
              }
              continue
            }

            val speechLike = isSpeechLikeFrame(frame, dynamicThreshold)

            // Continuous pre-roll + live utterance capture — AudioRecord is NEVER released or restarted!
            val completedUtterance =
              synchronized(assemblerLock) {
                utteranceAssembler.processFrame(
                  samples = pcmBuffer,
                  count = read,
                  isSpeechLike = speechLike,
                )
              }
            if (completedUtterance != null) {
              VoicePipelineDiagnostics.recordUtteranceReady(
                sampleCount = completedUtterance.pcmSampleCount,
                preRollSamples = completedUtterance.preRollSampleCount,
                wavBytes = completedUtterance.wavBytes.size,
                rms = completedUtterance.rms,
                peak = completedUtterance.peakAmplitude,
                voicedDurationMs = completedUtterance.voicedDurationMs,
              )
              onUtteranceCaptured(completedUtterance)
            }
          }
        } catch (e: Throwable) {
          if (running.get() && activeSessionId == mySession) {
            val err = e.localizedMessage ?: "মাইক্রোফোন লুপে ত্রুটি হয়েছে।"
            publishHealth(
              lastCaptureHealth.copy(
                isCapturing = false,
                readErrorCount = readErrors,
                zeroLengthReadCount = zeroReads,
                lastError = err,
              )
            )
            VoicePipelineDiagnostics.record(VoicePipelineState.VOICE_PIPELINE_ERROR, "AudioRecord loop error: $err")
            onHardwareError(err)
          }
        } finally {
          if (activeSessionId == mySession) {
            stopInternal(expectedSessionId = mySession)
            publishHealth(lastCaptureHealth.copy(isCapturing = false))
            onHardwareStateChanged(false)
          }
        }
      }
    return true
  }

  private fun publishHealth(health: CaptureHealthSnapshot) {
    lastCaptureHealth = health
    lastHealthPublishMs = System.currentTimeMillis()
    VoicePipelineDiagnostics.updateCaptureHealth(health)
  }

  private fun publishHealthThrottled(health: CaptureHealthSnapshot) {
    val now = System.currentTimeMillis()
    if (now - lastHealthPublishMs >= HEALTH_PUBLISH_INTERVAL_MS) {
      publishHealth(health)
    } else {
      lastCaptureHealth = health
    }
  }

  fun stop() {
    val prevSession = activeSessionId
    activeSessionId = sessionCounter.incrementAndGet()
    val job = captureJob
    captureJob = null
    synchronized(assemblerLock) {
      utteranceAssembler.reset()
    }
    stopInternal(expectedSessionId = prevSession, force = true)
    publishHealth(lastCaptureHealth.copy(isCapturing = false))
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
    const val SAMPLE_RATE_HZ = 16_000
    const val PRE_ROLL_MS = PcmPreRollUtteranceAssembler.DEFAULT_PRE_ROLL_MS
    const val END_SILENCE_MS = PcmPreRollUtteranceAssembler.DEFAULT_END_SILENCE_MS
    const val MAX_UTTERANCE_MS = PcmPreRollUtteranceAssembler.DEFAULT_MAX_UTTERANCE_MS
    const val MIN_VOICED_MS = PcmPreRollUtteranceAssembler.DEFAULT_MIN_VOICED_MS
    private const val FRAME_SAMPLES = 1024 // ~64ms per analysis window
    private const val TRIGGER_HOLD_MS = PcmPreRollUtteranceAssembler.DEFAULT_TRIGGER_HOLD_MS
    private const val ECHO_TAIL_SUPPRESSION_MS = 650L
    private const val SPEECH_TO_NOISE_RATIO = 2.4
    private const val MIN_SPEECH_RMS = 320.0
    private const val SILENT_FRAME_RMS = 15.0
    private const val SILENT_FRAMES_THRESHOLD = 45L // ~2.9s pure digital silence
    private const val DIGITAL_ZERO_WARNING_FRAMES = 32L // ~2s exact zeros
    private const val DIGITAL_ZERO_FALLBACK_FRAMES = 48L // ~3s exact zeros triggers MIC fallback once
    private const val HEALTH_PUBLISH_INTERVAL_MS = 750L
    private const val MAX_CONSECUTIVE_READ_ERRORS = 5

    data class FrameMetrics(
      val rms: Double,
      val peakAmplitude: Int,
      val zeroCrossingRate: Double,
      val normalizedLevel: Float,
      val decibels: Float,
    )

    fun analyzePcmFrame(samples: ShortArray, count: Int): FrameMetrics {
      if (count <= 0) return FrameMetrics(0.0, 0, 0.0, 0f, -60f)
      var sumSq = 0.0
      var peak = 0
      var zeroCrossings = 0
      var prev = samples[0].toInt()
      for (i in 0 until count) {
        val v = samples[i].toInt()
        val av = abs(v)
        if (av > peak) peak = av
        sumSq += v.toDouble() * v.toDouble()
        if ((v >= 0 && prev < 0) || (v < 0 && prev >= 0)) zeroCrossings++
        prev = v
      }
      val rms = sqrt(sumSq / count)
      val zcr = zeroCrossings.toDouble() / count
      val db = if (rms > 1.0) (20.0 * log10(rms / 32767.0)).toFloat().coerceIn(-60f, 0f) else -60f
      val normalized = ((db + 55f) / 48f).coerceIn(0f, 1f)
      return FrameMetrics(
        rms = rms,
        peakAmplitude = peak,
        zeroCrossingRate = zcr,
        normalizedLevel = normalized,
        decibels = db,
      )
    }

    /**
     * Distinguishes human speech energy from DC thumps or steady hiss.
     */
    fun isSpeechLikeFrame(metrics: FrameMetrics, thresholdRms: Double): Boolean {
      if (metrics.rms < thresholdRms) return false
      // Typical voiced/unvoiced speech ZCR at 16kHz lies comfortably in 0.015..0.48
      return abs(metrics.zeroCrossingRate) in 0.015..0.48
    }
  }
}
