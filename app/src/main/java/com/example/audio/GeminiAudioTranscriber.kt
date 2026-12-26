package com.example.audio

import android.util.Log
import com.example.model.SpeechLanguageMode
import com.example.service.VoicePipelineDiagnostics
import com.example.service.VoicePipelineState
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private const val TAG = "GeminiAudioTranscriber"
const val STT_PRIMARY_MODEL_ID = "gemini-4-hydrogen"
const val STT_FALLBACK_MODEL_ID = "gemini-3.5-flash-lite"
private const val STT_PRIMARY_TIMEOUT_MS = 16_000L
private const val STT_FALLBACK_TIMEOUT_MS = 20_000L
private const val MIN_WAV_BYTES = 44 + 640 // header + 20ms minimum PCM

sealed class AudioTranscriptionResult {
  data class Success(
    val transcript: String,
    val modelId: String,
    val latencyMs: Long,
  ) : AudioTranscriptionResult()

  data class EmptySpeech(
    val modelId: String,
    val latencyMs: Long,
  ) : AudioTranscriptionResult()

  data class Failed(
    val reasonCode: String,
    val errorMessage: String,
    val isTransient: Boolean,
    val isNetworkError: Boolean,
  ) : AudioTranscriptionResult()
}

/**
 * Zero-loss Bengali (`bn-BD`), English (`en-US`), and mixed-language Speech-to-Text engine
 * powered by Firebase AI Logic (`Firebase.ai`) multimodal audio input (`audio/wav`).
 *
 * Why this replaces `SpeechRecognizer` during continuous background listening:
 * - Android's standard `SpeechRecognizer` opens a brand-new mic session after `AudioRecord` stops,
 *   clipping the initial spoken words AND playing intrusive Android start/error beep tones.
 * - `GeminiAudioTranscriber` consumes the COMPLETE WAV utterance (1000ms pre-roll + speech + tail)
 *   captured by the single continuous `AudioRecord` session — zero microphone restart, zero lost
 *   opening syllables, zero Android SpeechRecognizer beep loops, and zero API key in the APK
 *   (authenticated through existing Firebase App Check).
 */
class GeminiAudioTranscriber(
  private val transcriberOverride: (suspend (wavBytes: ByteArray, languageMode: SpeechLanguageMode) -> AudioTranscriptionResult)? = null,
) {
  private val primaryModel: GenerativeModel by lazy {
    Firebase.ai.generativeModel(
      modelName = STT_PRIMARY_MODEL_ID,
      generationConfig =
        generationConfig {
          maxOutputTokens = 2048
          thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.LOW }
        },
    )
  }

  private val fallbackModel: GenerativeModel by lazy {
    Firebase.ai.generativeModel(
      modelName = STT_FALLBACK_MODEL_ID,
      generationConfig =
        generationConfig {
          maxOutputTokens = 2048
          thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.MINIMAL }
        },
    )
  }

  suspend fun transcribe(
    wavBytes: ByteArray,
    languageMode: SpeechLanguageMode,
    preRollMs: Long = PcmPreRollUtteranceAssembler.DEFAULT_PRE_ROLL_MS,
  ): AudioTranscriptionResult {
    if (wavBytes.size < MIN_WAV_BYTES) {
      VoicePipelineDiagnostics.updateModelStatus(STT_PRIMARY_MODEL_ID, "REJECTED: AUDIO_TOO_SHORT (${wavBytes.size}B)")
      return AudioTranscriptionResult.Failed(
        reasonCode = "AUDIO_TOO_SHORT",
        errorMessage = "Audio clip too short to transcribe (${wavBytes.size} bytes).",
        isTransient = true,
        isNetworkError = false,
      )
    }
    if (!PcmPreRollUtteranceAssembler.isValidPcmWav(wavBytes)) {
      VoicePipelineDiagnostics.updateModelStatus(STT_PRIMARY_MODEL_ID, "REJECTED: INVALID_WAV_HEADER")
      return AudioTranscriptionResult.Failed(
        reasonCode = "INVALID_WAV",
        errorMessage = "Captured audio did not contain a valid PCM-16 RIFF/WAVE header (${wavBytes.size} bytes).",
        isTransient = true,
        isNetworkError = false,
      )
    }
    VoicePipelineDiagnostics.updateModelStatus(STT_PRIMARY_MODEL_ID, "REQUESTING (${wavBytes.size}B, ${languageMode.name})")
    VoicePipelineDiagnostics.record(
      VoicePipelineState.SPEECH_RECOGNITION_ACTIVE,
      "pcm_wav=${wavBytes.size}B lang=${languageMode.name} preRoll=${preRollMs}ms model=$STT_PRIMARY_MODEL_ID",
    )

    val override = transcriberOverride
    if (override != null) {
      return try {
        val result = override(wavBytes, languageMode)
        recordResultStatus(result)
        result
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        classifyError(e).also(::recordResultStatus)
      }
    }

    val prompt = buildTranscriptionPrompt(languageMode)
    val startMs = System.currentTimeMillis()
    val payload =
      content {
        inlineData(wavBytes, "audio/wav")
        text(prompt)
      }

    return try {
      val raw =
        withTimeout(STT_PRIMARY_TIMEOUT_MS) {
          primaryModel.generateContent(payload).text.orEmpty()
        }
      toResult(raw, STT_PRIMARY_MODEL_ID, System.currentTimeMillis() - startMs).also(::recordResultStatus)
    } catch (e: CancellationException) {
      if (e !is TimeoutCancellationException) throw e
      currentCoroutineContext().ensureActive()
      tryFallback(payload, startMs, e)
    } catch (e: Throwable) {
      if (isTransientFailoverError(e)) {
        currentCoroutineContext().ensureActive()
        tryFallback(payload, startMs, e)
      } else {
        Log.w(TAG, "Primary STT failed without failover: ${e.message}", e)
        classifyError(e).also(::recordResultStatus)
      }
    }
  }

  private fun recordResultStatus(result: AudioTranscriptionResult) {
    when (result) {
      is AudioTranscriptionResult.Success ->
        VoicePipelineDiagnostics.updateModelStatus(result.modelId, "OK (${result.latencyMs}ms)")
      is AudioTranscriptionResult.EmptySpeech ->
        VoicePipelineDiagnostics.updateModelStatus(result.modelId, "EMPTY_SPEECH (${result.latencyMs}ms)")
      is AudioTranscriptionResult.Failed ->
        VoicePipelineDiagnostics.updateModelStatus(
          STT_PRIMARY_MODEL_ID,
          "FAILED [${result.reasonCode}]: ${result.errorMessage}",
        )
    }
  }

  private suspend fun tryFallback(
    payload: com.google.firebase.ai.type.Content,
    startMs: Long,
    primaryError: Throwable,
  ): AudioTranscriptionResult =
    try {
      Log.w(TAG, "Primary STT ($STT_PRIMARY_MODEL_ID) transient failure; failing over to $STT_FALLBACK_MODEL_ID: ${primaryError.message}")
      VoicePipelineDiagnostics.updateModelStatus(
        STT_FALLBACK_MODEL_ID,
        "FAILOVER from $STT_PRIMARY_MODEL_ID (${primaryError.javaClass.simpleName})",
      )
      val raw =
        withTimeout(STT_FALLBACK_TIMEOUT_MS) {
          fallbackModel.generateContent(payload).text.orEmpty()
        }
      toResult(raw, STT_FALLBACK_MODEL_ID, System.currentTimeMillis() - startMs).also(::recordResultStatus)
    } catch (e: CancellationException) {
      if (e !is TimeoutCancellationException) throw e
      classifyError(e).also(::recordResultStatus)
    } catch (e: Throwable) {
      Log.w(TAG, "Fallback STT ($STT_FALLBACK_MODEL_ID) failed: ${e.message}", e)
      classifyError(e).also(::recordResultStatus)
    }

  private fun toResult(rawText: String, modelId: String, latencyMs: Long): AudioTranscriptionResult {
    val clean = normalizeTranscript(rawText)
    return if (clean.isBlank()) {
      AudioTranscriptionResult.EmptySpeech(modelId = modelId, latencyMs = latencyMs)
    } else {
      AudioTranscriptionResult.Success(transcript = clean, modelId = modelId, latencyMs = latencyMs)
    }
  }

  companion object {
    private val NOISE_MARKERS =
      setOf(
        "silence",
        "no speech",
        "none",
        "empty",
        "noise",
        "inaudible",
        "[silence]",
        "[noise]",
        "[no speech]",
        "[inaudible]",
        "[blank_audio]",
        "(silence)",
        "(no speech)",
        "\"\"",
      )

    fun buildTranscriptionPrompt(languageMode: SpeechLanguageMode): String {
      val langHint =
        when (languageMode) {
          SpeechLanguageMode.BENGALI ->
            "The speaker usually speaks Bengali (bn-BD), English (en-US), or mixed Bengali-English (e.g., \"YouTube খোলো\", \"Telegram চালু করো\", \"JARVIS open YouTube\"). Write Bengali words in Bengali script and English app names/phrases cleanly in Latin script (or as naturally spoken)."
          SpeechLanguageMode.ENGLISH ->
            "The speaker usually speaks English (en-US), possibly mixed with Bengali names/words. Transcribe accurately in the spoken language."
          SpeechLanguageMode.AUTO ->
            "Auto-detect Bengali (bn-BD), English (en-US), or mixed Bengali-English speech accurately."
        }
      return """
        Transcribe the spoken words in this audio EXACTLY verbatim from the very first word to the last word.
        $langHint
        Rules:
        - Output ONLY the plain transcript text.
        - Do NOT answer questions, execute commands, add commentary, labels, or quotes.
        - If the audio contains only silence, breathing, clicks, TV background, or unintelligible noise with no clear speech, output an empty string.
      """.trimIndent()
    }

    fun normalizeTranscript(raw: String): String {
      val trimmed = raw.trim().removePrefix("\"").removeSuffix("\"").trim()
      if (trimmed.isBlank()) return ""
      if (trimmed.lowercase() in NOISE_MARKERS) return ""
      return trimmed
    }

    fun isTransientFailoverError(e: Throwable): Boolean {
      if (e is TimeoutCancellationException || e is RequestTimeoutException || e is QuotaExceededException) {
        return true
      }
      val msg = e.message.orEmpty().lowercase()
      if (Regex("\\b(?:400|401|403)\\b").containsMatchIn(msg)) return false
      return (e is ServerException && Regex("\\b(?:429|503|504)\\b").containsMatchIn(msg)) ||
        "429" in msg ||
        "503" in msg ||
        "504" in msg ||
        "overloaded" in msg ||
        "resource_exhausted" in msg ||
        "quota" in msg
    }

    fun classifyError(e: Throwable): AudioTranscriptionResult.Failed {
      val lower = e.message.orEmpty().lowercase()
      val root = generateSequence(e) { it.cause }.toList()
      val isNetwork =
        root.any { it is UnknownHostException || it is SocketTimeoutException || it is IOException } ||
          "network" in lower ||
          "unable to resolve host" in lower
      val isTimeout =
        root.any { it is TimeoutCancellationException || it is RequestTimeoutException || it is SocketTimeoutException } ||
          "timed out" in lower ||
          "deadline exceeded" in lower
      return when {
        e is QuotaExceededException || "429" in lower || "quota" in lower || "resource_exhausted" in lower ->
          AudioTranscriptionResult.Failed(
            reasonCode = "QUOTA_EXCEEDED",
            errorMessage = "Speech transcription rate limit/quota reached (HTTP 429). Retrying after cooldown.",
            isTransient = true,
            isNetworkError = false,
          )
        "app check" in lower || "401" in lower || "403" in lower || "permission_denied" in lower ->
          AudioTranscriptionResult.Failed(
            reasonCode = "APP_CHECK_OR_AUTH",
            errorMessage = "Firebase App Check rejected audio transcription (401/403).",
            isTransient = false,
            isNetworkError = false,
          )
        "404" in lower || "not found" in lower || "not supported" in lower ->
          AudioTranscriptionResult.Failed(
            reasonCode = "MODEL_UNAVAILABLE",
            errorMessage = "Gemini audio transcription model unavailable ($STT_PRIMARY_MODEL_ID).",
            isTransient = false,
            isNetworkError = false,
          )
        isTimeout ->
          AudioTranscriptionResult.Failed(
            reasonCode = "TIMEOUT",
            errorMessage = "Speech transcription timed out.",
            isTransient = true,
            isNetworkError = false,
          )
        isNetwork ->
          AudioTranscriptionResult.Failed(
            reasonCode = "OFFLINE",
            errorMessage = "Network unavailable for speech transcription.",
            isTransient = true,
            isNetworkError = true,
          )
        else ->
          AudioTranscriptionResult.Failed(
            reasonCode = "STT_ERROR",
            errorMessage = "Speech transcription failed: ${e.message?.take(120) ?: e.javaClass.simpleName}",
            isTransient = true,
            isNetworkError = false,
          )
      }
    }
  }
}
