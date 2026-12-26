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

/**
 * User-visible 8-stage diagnostic summary flow for the expandable Voice Pipeline Diagnostics panel.
 */
enum class PipelineDisplayStage(val label: String) {
  MIC_CAPTURE("MIC_CAPTURE"),
  UTTERANCE_READY("UTTERANCE_READY"),
  GEMINI_REQUEST("GEMINI_REQUEST"),
  TRANSCRIPT_RECEIVED("TRANSCRIPT_RECEIVED"),
  INTENT_ROUTED("INTENT_ROUTED"),
  COMMAND_EXECUTED("COMMAND_EXECUTED"),
  GEMINI_RESPONSE("GEMINI_RESPONSE"),
  AOEDE_PLAYBACK("AOEDE_PLAYBACK"),
}

data class CaptureHealthSnapshot(
  val isCapturing: Boolean = false,
  val audioSourceLabel: String = "VOICE_RECOGNITION",
  val sampleRateHz: Int = 16_000,
  val channelLabel: String = "MONO",
  val formatLabel: String = "PCM_16BIT",
  val minBufferBytes: Int = 0,
  val allocatedBufferBytes: Int = 0,
  val framesRead: Long = 0L,
  val totalSamplesRead: Long = 0L,
  val zeroLengthReadCount: Long = 0L,
  val readErrorCount: Long = 0L,
  val lastRms: Double = 0.0,
  val lastPeakAmplitude: Int = 0,
  val lastDb: Float = -60f,
  val silenceDurationMs: Long = 0L,
  val activeVadThresholdRms: Double = 0.0,
  val silentInputDetected: Boolean = false,
  val permissionGranted: Boolean = false,
  val lastError: String? = null,
) {
  fun toReadableSummary(): String =
    "capturing=$isCapturing src=$audioSourceLabel perm=$permissionGranted ${sampleRateHz}Hz/$channelLabel/$formatLabel " +
      "buf=${allocatedBufferBytes}B(min=${minBufferBytes}B) reads=$framesRead zero=$zeroLengthReadCount " +
      "errs=$readErrorCount rms=${"%.1f".format(lastRms)} peak=$lastPeakAmplitude dB=${"%.1f".format(lastDb)} " +
      "silence=${silenceDurationMs}ms silent=$silentInputDetected" +
      (if (!lastError.isNullOrBlank()) " err=$lastError" else "")
}

data class DiagnosticTraceRecord(
  val id: String,
  val timestampMs: Long = System.currentTimeMillis(),
  val transcript: String = "",
  val selectedModel: String = "",
  val apiRequestStatus: String = "PENDING",
  val responseStatus: String = "PENDING",
  val commandClassification: String = "",
  val selectedFunction: String = "",
  val functionArgs: String = "",
  val executionResult: String = "",
  val ttsPlaybackResult: String = "PENDING",
  val errorDetail: String = "",
) {
  fun formattedCompact(): String {
    val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))
    val parts =
      buildList {
        add("[$time]")
        if (commandClassification.isNotBlank()) add(commandClassification)
        if (selectedModel.isNotBlank()) add("model=$selectedModel")
        if (apiRequestStatus.isNotBlank()) add("req=$apiRequestStatus")
        if (responseStatus.isNotBlank()) add("resp=$responseStatus")
        if (selectedFunction.isNotBlank()) {
          val argsText = if (functionArgs.isNotBlank()) "($functionArgs)" else "()"
          add("fn=$selectedFunction$argsText")
        }
        if (executionResult.isNotBlank()) add("exec=$executionResult")
        if (ttsPlaybackResult.isNotBlank()) add("tts=$ttsPlaybackResult")
        if (errorDetail.isNotBlank()) add("err=$errorDetail")
      }
    return parts.joinToString(" | ")
  }
}

data class VoicePipelineSnapshot(
  val currentStage: VoicePipelineState? = null,
  val lastSuccessfulStage: VoicePipelineState? = null,
  val lastDisplayStage: PipelineDisplayStage? = null,
  val stageStatuses: Map<PipelineDisplayStage, String> = emptyMap(),
  val lastUtteranceSampleCount: Int = 0,
  val lastUtterancePreRollSamples: Int = 0,
  val lastUtteranceRms: Double = 0.0,
  val lastUtterancePeak: Int = 0,
  val lastWavByteCount: Int = 0,
  val lastTranscript: String = "",
  val lastRoutingDestination: String = "",
  val lastModelName: String = "",
  val lastModelStatus: String = "IDLE",
  val lastCommandAndResult: String = "",
  val aoedePlaybackStatus: String = "IDLE",
  val listeningModeLabel: String = "CONTINUOUS_COMMAND",
  val wakeWordRequired: Boolean = false,
  val appCheckStatus: String = "UNKNOWN",
  val lastError: String? = null,
  val captureHealth: CaptureHealthSnapshot = CaptureHealthSnapshot(),
  val recentEvents: List<VoicePipelineEvent> = emptyList(),
  val recentTraces: List<DiagnosticTraceRecord> = emptyList(),
)

/**
 * Thread-safe, zero-fake diagnostic hub capturing truthful end-to-end voice pipeline events
 * from AudioRecord -> Pre-Roll WAV -> Gemini STT -> Intent Router -> Gemini AI Brain / App Control -> Aoede TTS -> MediaPlayer.
 * Strictly redacts any accidental API keys, tokens, or secrets before storing or displaying.
 */
object VoicePipelineDiagnostics {
  private const val MAX_EVENTS = 40
  private val lock = Any()

  private val SECRET_REDACTION_PATTERNS =
    listOf(
      Regex("""AIza[0-9A-Za-z\-_]{16,}"""),
      Regex("""(?i)bearer\s+[0-9A-Za-z\-_\.=]+"""),
      Regex("""(?i)(api[_-]?key|debug[_-]?secret|debug[_-]?token|auth[_-]?token|app[_-]?check[_-]?token)\s*[:=]\s*[^\s,;]+"""),
    )

  private val _snapshot = MutableStateFlow(VoicePipelineSnapshot())
  val snapshot: StateFlow<VoicePipelineSnapshot> = _snapshot.asStateFlow()

  fun sanitize(text: String): String {
    var out = text.trim()
    for (pattern in SECRET_REDACTION_PATTERNS) {
      out = out.replace(pattern, "[REDACTED]")
    }
    return out.take(240)
  }

  fun record(stage: VoicePipelineState, detail: String = "", nowMs: Long = System.currentTimeMillis()) {
    val cleanDetail = sanitize(detail)
    val event = VoicePipelineEvent(stage = stage, detail = cleanDetail, timestampMs = nowMs)
    synchronized(lock) {
      val cur = _snapshot.value
      val nextEvents = (cur.recentEvents + event).takeLast(MAX_EVENTS)
      val displayStage = mapToDisplayStage(stage)
      val nextStatuses = cur.stageStatuses.toMutableMap()
      if (displayStage != null) {
        nextStatuses[displayStage] =
          when {
            stage == VoicePipelineState.VOICE_PIPELINE_ERROR -> "ERROR: ${cleanDetail.ifBlank { "error" }}"
            cleanDetail.isBlank() -> "OK"
            else -> "OK: ${cleanDetail.take(64)}"
          }
      }
      _snapshot.value =
        cur.copy(
          currentStage = stage,
          lastSuccessfulStage =
            if (stage != VoicePipelineState.VOICE_PIPELINE_ERROR) stage else cur.lastSuccessfulStage,
          lastDisplayStage = displayStage ?: cur.lastDisplayStage,
          stageStatuses = nextStatuses,
          lastTranscript = if (stage == VoicePipelineState.TRANSCRIPT_RECEIVED) cleanDetail else cur.lastTranscript,
          lastRoutingDestination =
            if (stage == VoicePipelineState.INTENT_ROUTED) cleanDetail else cur.lastRoutingDestination,
          lastCommandAndResult =
            if (stage == VoicePipelineState.APP_COMMAND_EXECUTED) cleanDetail else cur.lastCommandAndResult,
          lastError = if (stage == VoicePipelineState.VOICE_PIPELINE_ERROR) cleanDetail else cur.lastError,
          recentEvents = nextEvents,
        )
    }
  }

  fun recordUtteranceReady(
    sampleCount: Int,
    preRollSamples: Int,
    wavBytes: Int,
    rms: Double,
    peak: Int,
    voicedDurationMs: Long,
  ) {
    synchronized(lock) {
      val cur = _snapshot.value
      val nextStatuses = cur.stageStatuses.toMutableMap()
      nextStatuses[PipelineDisplayStage.UTTERANCE_READY] =
        "OK: ${sampleCount}s / ${wavBytes}B / RMS ${"%.0f".format(rms)}"
      _snapshot.value =
        cur.copy(
          lastDisplayStage = PipelineDisplayStage.UTTERANCE_READY,
          stageStatuses = nextStatuses,
          lastUtteranceSampleCount = sampleCount,
          lastUtterancePreRollSamples = preRollSamples,
          lastUtteranceRms = rms,
          lastUtterancePeak = peak,
          lastWavByteCount = wavBytes,
        )
    }
    record(
      VoicePipelineState.SPEECH_RECOGNITION_ACTIVE,
      "UTTERANCE_READY samples=$sampleCount(pre=$preRollSamples) wav=${wavBytes}B rms=${"%.1f".format(rms)} peak=$peak voiced=${voicedDurationMs}ms",
    )
  }

  fun updateModelStatus(modelName: String, status: String, isRequestStage: Boolean = true) {
    val cleanModel = sanitize(modelName).take(64)
    val cleanStatus = sanitize(status).take(120)
    synchronized(lock) {
      val cur = _snapshot.value
      val nextStatuses = cur.stageStatuses.toMutableMap()
      val key =
        if (isRequestStage) PipelineDisplayStage.GEMINI_REQUEST
        else PipelineDisplayStage.GEMINI_RESPONSE
      nextStatuses[key] = "$cleanModel: $cleanStatus".take(96)
      _snapshot.value =
        cur.copy(
          stageStatuses = nextStatuses,
          lastModelName = cleanModel,
          lastModelStatus = cleanStatus,
        )
    }
  }

  fun updateCommandResult(commandAndResult: String, succeeded: Boolean) {
    val clean = sanitize(commandAndResult)
    synchronized(lock) {
      val cur = _snapshot.value
      val nextStatuses = cur.stageStatuses.toMutableMap()
      nextStatuses[PipelineDisplayStage.COMMAND_EXECUTED] =
        (if (succeeded) "OK: " else "FAILED: ") + clean.take(80)
      _snapshot.value =
        cur.copy(
          stageStatuses = nextStatuses,
          lastCommandAndResult = clean,
        )
    }
  }

  fun updateAoedeStatus(status: String) {
    val clean = sanitize(status).take(120)
    synchronized(lock) {
      val cur = _snapshot.value
      val nextStatuses = cur.stageStatuses.toMutableMap()
      nextStatuses[PipelineDisplayStage.AOEDE_PLAYBACK] = clean.take(96)
      val nextTraces =
        if (cur.recentTraces.isNotEmpty()) {
          cur.recentTraces.dropLast(1) + cur.recentTraces.last().copy(ttsPlaybackResult = clean)
        } else {
          cur.recentTraces
        }
      _snapshot.value =
        cur.copy(
          stageStatuses = nextStatuses,
          aoedePlaybackStatus = clean,
          recentTraces = nextTraces,
        )
    }
  }

  private const val MAX_TRACES = 20

  fun startTrace(
    traceId: String,
    transcript: String,
    classification: String = "",
    nowMs: Long = System.currentTimeMillis(),
  ) {
    val record =
      DiagnosticTraceRecord(
        id = traceId,
        timestampMs = nowMs,
        transcript = sanitize(transcript),
        commandClassification = sanitize(classification).take(32),
      )
    synchronized(lock) {
      val cur = _snapshot.value
      val nextTraces = (cur.recentTraces + record).takeLast(MAX_TRACES)
      _snapshot.value = cur.copy(recentTraces = nextTraces)
    }
  }

  fun updateTrace(
    traceId: String,
    selectedModel: String? = null,
    apiRequestStatus: String? = null,
    responseStatus: String? = null,
    commandClassification: String? = null,
    selectedFunction: String? = null,
    functionArgs: String? = null,
    executionResult: String? = null,
    ttsPlaybackResult: String? = null,
    errorDetail: String? = null,
  ) {
    synchronized(lock) {
      val cur = _snapshot.value
      val idx = cur.recentTraces.indexOfLast { it.id == traceId }
      if (idx < 0) return
      val existing = cur.recentTraces[idx]
      val updated =
        existing.copy(
          selectedModel = selectedModel?.let { sanitize(it).take(48) } ?: existing.selectedModel,
          apiRequestStatus = apiRequestStatus?.let { sanitize(it).take(48) } ?: existing.apiRequestStatus,
          responseStatus = responseStatus?.let { sanitize(it).take(64) } ?: existing.responseStatus,
          commandClassification = commandClassification?.let { sanitize(it).take(32) } ?: existing.commandClassification,
          selectedFunction = selectedFunction?.let { sanitize(it).take(48) } ?: existing.selectedFunction,
          functionArgs = functionArgs?.let { sanitize(it).take(120) } ?: existing.functionArgs,
          executionResult = executionResult?.let { sanitize(it).take(140) } ?: existing.executionResult,
          ttsPlaybackResult = ttsPlaybackResult?.let { sanitize(it).take(80) } ?: existing.ttsPlaybackResult,
          errorDetail = errorDetail?.let { sanitize(it).take(160) } ?: existing.errorDetail,
        )
      val mutable = cur.recentTraces.toMutableList()
      mutable[idx] = updated
      _snapshot.value = cur.copy(recentTraces = mutable)
    }
  }

  fun updateEnvironmentStatus(
    listeningModeLabel: String? = null,
    wakeWordRequired: Boolean? = null,
    appCheckStatus: String? = null,
  ) {
    synchronized(lock) {
      val cur = _snapshot.value
      val nextMode = listeningModeLabel?.let(::sanitize) ?: cur.listeningModeLabel
      val nextWakeReq =
        wakeWordRequired
          ?: if (listeningModeLabel != null) nextMode == "WAKE_WORD" else cur.wakeWordRequired
      _snapshot.value =
        cur.copy(
          listeningModeLabel = nextMode,
          wakeWordRequired = nextWakeReq,
          appCheckStatus = appCheckStatus?.let(::sanitize) ?: cur.appCheckStatus,
        )
    }
  }

  fun updateCaptureHealth(health: CaptureHealthSnapshot) {
    synchronized(lock) {
      val cur = _snapshot.value
      val nextStatuses = cur.stageStatuses.toMutableMap()
      nextStatuses[PipelineDisplayStage.MIC_CAPTURE] =
        when {
          !health.permissionGranted -> "NO_PERMISSION"
          !health.isCapturing -> health.lastError?.let { "STOPPED: ${it.take(40)}" } ?: "STOPPED"
          health.silentInputDetected -> "SILENT_INPUT (rms=${"%.0f".format(health.lastRms)})"
          else -> "ACTIVE (${health.audioSourceLabel} rms=${"%.0f".format(health.lastRms)} pk=${health.lastPeakAmplitude})"
        }
      _snapshot.value =
        cur.copy(
          captureHealth = health,
          stageStatuses = nextStatuses,
        )
    }
  }

  fun clearErrorForNextTurn() {
    synchronized(lock) {
      _snapshot.value = _snapshot.value.copy(lastError = null)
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

  private fun mapToDisplayStage(stage: VoicePipelineState): PipelineDisplayStage? =
    when (stage) {
      VoicePipelineState.MIC_CAPTURE_ACTIVE -> PipelineDisplayStage.MIC_CAPTURE
      VoicePipelineState.SPEECH_RECOGNITION_ACTIVE -> PipelineDisplayStage.GEMINI_REQUEST
      VoicePipelineState.TRANSCRIPT_RECEIVED -> PipelineDisplayStage.TRANSCRIPT_RECEIVED
      VoicePipelineState.INTENT_ROUTED -> PipelineDisplayStage.INTENT_ROUTED
      VoicePipelineState.APP_COMMAND_EXECUTED -> PipelineDisplayStage.COMMAND_EXECUTED
      VoicePipelineState.GEMINI_REQUEST_STARTED -> PipelineDisplayStage.GEMINI_REQUEST
      VoicePipelineState.GEMINI_RESPONSE_RECEIVED -> PipelineDisplayStage.GEMINI_RESPONSE
      VoicePipelineState.TTS_SYNTHESIS_STARTED,
      VoicePipelineState.AUDIO_PLAYBACK_STARTED,
      VoicePipelineState.AUDIO_PLAYBACK_COMPLETED -> PipelineDisplayStage.AOEDE_PLAYBACK
      VoicePipelineState.VOICE_PIPELINE_ERROR -> null
    }
}
