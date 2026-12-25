package com.example.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Exact end-to-end voice pipeline diagnostic stages.
 * Kept internal to diagnostics/telemetry — never replaces the binary ON/OFF bottom indicator.
 */
enum class VoicePipelineState {
  MIC_CAPTURE_ACTIVE,
  SPEECH_RECOGNITION_ACTIVE,
  TRANSCRIPT_RECEIVED,
  INTENT_ROUTED,
  GEMINI_REQUEST_STARTED,
  GEMINI_RESPONSE_RECEIVED,
  TTS_SYNTHESIS_STARTED,
  AUDIO_PLAYBACK_STARTED,
  AUDIO_PLAYBACK_COMPLETED,
  APP_COMMAND_EXECUTED,
  VOICE_PIPELINE_ERROR,
}

data class VoicePipelineEvent(
  val stage: VoicePipelineState,
  val detail: String,
  val timestampMs: Long = System.currentTimeMillis(),
) {
  fun formattedLine(): String {
    val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
    return "[$time] ${stage.name}: $detail"
  }
}

data class CaptureHealthSnapshot(
  val isCapturing: Boolean = false,
  val sampleRateHz: Int = 16_000,
  val channelLabel: String = "MONO",
  val formatLabel: String = "PCM_16BIT",
  val minBufferBytes: Int = 0,
  val allocatedBufferBytes: Int = 0,
  val framesRead: Long = 0L,
  val zeroLengthReadCount: Long = 0L,
  val readErrorCount: Long = 0L,
  val lastRms: Double = 0.0,
  val lastDb: Float = -60f,
  val silentInputDetected: Boolean = false,
  val permissionGranted: Boolean = false,
  val lastError: String? = null,
) {
  fun toReadableSummary(): String =
    "capturing=$isCapturing perm=$permissionGranted ${sampleRateHz}Hz/$channelLabel/$formatLabel " +
      "buf=${allocatedBufferBytes}B(min=${minBufferBytes}B) reads=$framesRead zero=$zeroLengthReadCount " +
      "errs=$readErrorCount rms=${"%.1f".format(lastRms)} dB=${"%.1f".format(lastDb)} silent=$silentInputDetected" +
      (if (!lastError.isNullOrBlank()) " err=$lastError" else "")
}

data class VoicePipelineSnapshot(
  val currentStage: VoicePipelineState? = null,
  val lastTranscript: String = "",
  val lastRoutingDestination: String = "",
  val lastError: String? = null,
  val captureHealth: CaptureHealthSnapshot = CaptureHealthSnapshot(),
  val recentEvents: List<VoicePipelineEvent> = emptyList(),
)

/**
 * Thread-safe, zero-fake diagnostic hub capturing truthful end-to-end voice pipeline events
 * from AudioRecord -> SpeechRecognizer -> Intent Router -> Gemini AI Brain -> Aoede TTS -> MediaPlayer.
 */
object VoicePipelineDiagnostics {
  private const val MAX_EVENTS = 40
  private val lock = Any()

  private val _snapshot = MutableStateFlow(VoicePipelineSnapshot())
  val snapshot: StateFlow<VoicePipelineSnapshot> = _snapshot.asStateFlow()

  fun record(stage: VoicePipelineState, detail: String = "", nowMs: Long = System.currentTimeMillis()) {
    val cleanDetail = detail.trim().take(240)
    val event = VoicePipelineEvent(stage = stage, detail = cleanDetail, timestampMs = nowMs)
    synchronized(lock) {
      val cur = _snapshot.value
      val nextEvents = (cur.recentEvents + event).takeLast(MAX_EVENTS)
      _snapshot.value =
        cur.copy(
          currentStage = stage,
          lastTranscript = if (stage == VoicePipelineState.TRANSCRIPT_RECEIVED) cleanDetail else cur.lastTranscript,
          lastRoutingDestination =
            if (stage == VoicePipelineState.INTENT_ROUTED) cleanDetail else cur.lastRoutingDestination,
          lastError = if (stage == VoicePipelineState.VOICE_PIPELINE_ERROR) cleanDetail else cur.lastError,
          recentEvents = nextEvents,
        )
    }
  }

  fun updateCaptureHealth(health: CaptureHealthSnapshot) {
    synchronized(lock) {
      val cur = _snapshot.value
      _snapshot.value = cur.copy(captureHealth = health)
    }
  }

  fun resetForTesting() {
    synchronized(lock) {
      _snapshot.value = VoicePipelineSnapshot()
    }
  }

  fun formatRecentLog(limit: Int = 8): String {
    val events = _snapshot.value.recentEvents.takeLast(limit.coerceIn(1, MAX_EVENTS))
    if (events.isEmpty()) return "No pipeline events yet."
    return events.joinToString("\n") { it.formattedLine() }
  }
}
