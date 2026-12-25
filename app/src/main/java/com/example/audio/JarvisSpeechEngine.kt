package com.example.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.model.SpeechLanguageMode
import com.example.model.VoiceGender
import java.util.Locale
import java.util.UUID
import kotlin.math.pow

private const val TAG = "JarvisSpeechEngine"

/**
 * Manages real Android SpeechRecognizer with Bengali-first (`bn-BD`) priority
 * plus Bengali-English mixed speech support and real-time RMS voice intensity
 * updates for the Golden Core.
 *
 * STRICT TWO-VOICE-ONLY POLICY:
 * Android Default TTS / Google TTS / System Voices are permanently disabled for speech output.
 * SpeechRecognizer is used strictly for voice INPUT (STT) and offline wake-word verification.
 */
class JarvisSpeechEngine(private val context: Context) {
  private val mainHandler = Handler(Looper.getMainLooper())
  private var speechRecognizer: SpeechRecognizer? = null
  private var activeFinishedFlag: java.util.concurrent.atomic.AtomicBoolean? = null
  private val requestSequence = java.util.concurrent.atomic.AtomicLong(0L)
  private var tts: TextToSpeech? = null
  private var ttsReady: Boolean = false
  @Volatile private var activeUtteranceId: String? = null
  private var activeBands = FloatArray(8) { 0f }
  @Volatile private var neuralSpeechReady: Boolean = false
  @Volatile private var neuralSpeechHandler: (
    text: String,
    gender: VoiceGender,
    languageMode: SpeechLanguageMode,
    voiceSpeed: Float,
    voiceVolume: Float,
    queueAdd: Boolean,
    onStatus: (String) -> Unit,
  ) -> Boolean = { _, _, _, _, _, _, _ -> false }
  @Volatile private var neuralStopHandler: () -> Unit = {}

  val isRecognitionSupported: Boolean
    get() = SpeechRecognizer.isRecognitionAvailable(context)

  /**
   * Attaches the active neural AI speech pipeline (e.g., Gemini 3.1 Flash TTS via
   * Firebase AI Logic or configured HTTPS voice proxy). Never uses Android system TTS.
   */
  fun setNeuralSpeechHandler(
    isReady: Boolean = true,
    onStop: () -> Unit = {},
    handler: (
      text: String,
      gender: VoiceGender,
      languageMode: SpeechLanguageMode,
      voiceSpeed: Float,
      voiceVolume: Float,
      queueAdd: Boolean,
      onStatus: (String) -> Unit,
    ) -> Boolean,
  ) {
    neuralSpeechReady = isReady
    neuralStopHandler = onStop
    neuralSpeechHandler = handler
  }

  fun clearNeuralSpeechHandler() {
    neuralSpeechReady = false
    neuralStopHandler = {}
    neuralSpeechHandler = { _, _, _, _, _, _, _ -> false }
  }

  fun initTts(onStatus: (String) -> Unit, onSpeakingChanged: (Boolean) -> Unit) {
    ttsReady = neuralSpeechReady
    onSpeakingChanged(false)
    if (neuralSpeechReady) {
      onStatus("স্বয়ংক্রিয় AI ভয়েস পাইপলাইন প্রস্তুত (Gemini 3.1 Flash TTS • Android Default TTS নিষ্ক্রিয়)।")
    } else {
      onStatus("AI ভয়েস পাইপলাইন এখনো যুক্ত হয়নি — Android/System TTS নিষ্ক্রিয় রাখা হয়েছে।")
    }
  }

  fun speak(
    text: String,
    gender: VoiceGender,
    languageMode: SpeechLanguageMode,
    voiceSpeed: Float = 1.0f,
    voiceVolume: Float = 1.0f,
    queueAdd: Boolean = false,
    onStatus: (String) -> Unit,
  ): Boolean {
    if (text.isBlank()) return false
    if (!neuralSpeechReady) {
      onStatus("AI ভয়েস আউটপুট প্রস্তুত নয়। Android Default / System TTS ব্যবহার করা হয়নি।")
      return false
    }
    return neuralSpeechHandler(
      text,
      gender,
      languageMode,
      voiceSpeed,
      voiceVolume,
      queueAdd,
      onStatus,
    )
  }

  fun speakWithProfile(
    text: String,
    profile: com.example.model.VoiceProfile,
    emotion: com.example.model.EmotionalSpeechStyle,
    languageMode: SpeechLanguageMode,
    userSpeedMultiplier: Float = 1.0f,
    voiceVolume: Float = 1.0f,
    queueAdd: Boolean = false,
    onStatus: (String) -> Unit,
  ): Boolean {
    if (text.isBlank()) return false
    if (!neuralSpeechReady) {
      onStatus("AI ভয়েস আউটপুট প্রস্তুত নয়। Android Default / System TTS ব্যবহার করা হয়নি।")
      return false
    }
    val effectiveSpeed = (profile.speed * emotion.rateMultiplier * userSpeedMultiplier).coerceIn(0.6f, 1.65f)
    return neuralSpeechHandler(
      text,
      profile.gender,
      languageMode,
      effectiveSpeed,
      voiceVolume,
      queueAdd,
      onStatus,
    )
  }

  fun stopSpeaking() {
    activeUtteranceId = null
    try {
      neuralStopHandler()
    } catch (_: Throwable) {
    }
    try {
      tts?.stop()
    } catch (_: Throwable) {
    }
  }

  fun startListening(
    languageMode: SpeechLanguageMode,
    onReady: () -> Unit,
    onAudioLevel: (VoiceAudioSample) -> Unit,
    onPartialText: (String) -> Unit,
    onFinalText: (String) -> Unit,
    onError: (String, Boolean) -> Unit,
    preferOffline: Boolean = false,
    onResultsWithConfidence: ((List<String>, FloatArray?) -> Unit)? = null,
  ) {
    val myRequest = requestSequence.incrementAndGet()
    mainHandler.post {
      if (requestSequence.get() != myRequest) return@post
      if (!SpeechRecognizer.isRecognitionAvailable(context)) {
        onError(
          if (languageMode == SpeechLanguageMode.ENGLISH) {
            "Android Speech Recognition service is not available on this device."
          } else {
            "এই ডিভাইসে Android ভয়েস রেকগনিশন সেবা চালু নেই।"
          },
          false,
        )
        return@post
      }

      stopListeningInternal()

      try {
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer = recognizer
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        activeFinishedFlag = finished

        recognizer.setRecognitionListener(
          object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
              if (!finished.get() && requestSequence.get() == myRequest) {
                com.example.service.VoicePipelineDiagnostics.record(
                  com.example.service.VoicePipelineState.SPEECH_RECOGNITION_ACTIVE,
                  "lang=${resolvePrimaryLanguageTag(languageMode)} offline=$preferOffline",
                )
                onReady()
              }
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
              if (finished.get() || requestSequence.get() != myRequest) return
              val clamped = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
              val normalized = clamped.toDouble().pow(0.75).toFloat().coerceIn(0f, 1f)
              for (i in 0 until 8) {
                val offset = ((i - 3.5f) * 0.08f)
                val target = (normalized * (1f - kotlin.math.abs(offset))).coerceIn(0f, 1f)
                activeBands[i] = activeBands[i] * 0.45f + target * 0.55f
              }
              val mappedDb = (-60f + normalized * 54f).coerceIn(-60f, 0f)
              onAudioLevel(
                VoiceAudioSample(
                  normalizedLevel = normalized,
                  decibels = mappedDb,
                  waveformBands = activeBands.toList(),
                )
              )
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
              if (requestSequence.get() != myRequest) {
                releaseRecognizerOnly(recognizer)
                return
              }
              if (!finished.compareAndSet(false, true)) return
              val isNoMatch =
                error == SpeechRecognizer.ERROR_NO_MATCH ||
                  error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
              val isEn = languageMode == SpeechLanguageMode.ENGLISH
              val msg = formatRecognitionErrorMessage(error, isEn)
              if (!isNoMatch) {
                com.example.service.VoicePipelineDiagnostics.record(
                  com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR,
                  "SpeechRecognizer error=$error ($msg)",
                )
              }
              releaseRecognizerOnly(recognizer)
              onError(msg, isNoMatch)
            }

            override fun onResults(results: Bundle?) {
              if (requestSequence.get() != myRequest) {
                releaseRecognizerOnly(recognizer)
                return
              }
              if (!finished.compareAndSet(false, true)) return
              val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
              val confidences = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
              val best = pickBestRecognitionCandidate(matches, languageMode)
              releaseRecognizerOnly(recognizer)
              if (onResultsWithConfidence != null) {
                onResultsWithConfidence(matches, confidences)
              } else if (best.isNotEmpty()) {
                onFinalText(best)
              } else {
                onError("কথা স্পষ্টভাবে বোঝা যায়নি, স্যার। অনুগ্রহ করে আবার বলুন।", true)
              }
            }

            override fun onPartialResults(partialResults: Bundle?) {
              if (finished.get() || requestSequence.get() != myRequest) return
              val matches =
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
              val partial = pickBestRecognitionCandidate(matches, languageMode)
              if (partial.isNotEmpty()) {
                onPartialText(partial)
              }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
          }
        )

        val intent = buildSpeechIntent(languageMode, preferOffline = preferOffline)
        recognizer.startListening(intent)
      } catch (e: Exception) {
        Log.e(TAG, "Failed to start SpeechRecognizer", e)
        com.example.service.VoicePipelineDiagnostics.record(
          com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR,
          "SpeechRecognizer start exception: ${e.localizedMessage ?: e.javaClass.simpleName}",
        )
        onError(e.localizedMessage ?: "ভয়েস রেকগনিশন চালু করা যায়নি।", false)
      }
    }
  }

  fun stopListening() {
    requestSequence.incrementAndGet()
    mainHandler.post { stopListeningInternal() }
  }

  private fun releaseRecognizerOnly(recognizer: SpeechRecognizer) {
    try {
      recognizer.destroy()
    } catch (_: Throwable) {
    }
    if (speechRecognizer === recognizer) {
      speechRecognizer = null
      activeFinishedFlag = null
    }
    activeBands = FloatArray(8) { 0f }
  }

  private fun stopListeningInternal() {
    activeFinishedFlag?.set(true)
    activeFinishedFlag = null
    val rec = speechRecognizer
    speechRecognizer = null
    if (rec != null) {
      try {
        rec.stopListening()
        rec.cancel()
        rec.destroy()
      } catch (_: Throwable) {
      }
    }
    activeBands = FloatArray(8) { 0f }
  }

  fun release() {
    stopListening()
    activeUtteranceId = null
    try {
      tts?.stop()
      tts?.shutdown()
    } catch (_: Throwable) {
    }
    tts = null
  }

  companion object {
    fun resolvePrimaryLanguageTag(languageMode: SpeechLanguageMode): String =
      when (languageMode) {
        SpeechLanguageMode.BENGALI -> "bn-BD"
        SpeechLanguageMode.AUTO -> "bn-BD"
        SpeechLanguageMode.ENGLISH -> "en-US"
      }

    fun formatRecognitionErrorMessage(error: Int, isEnglish: Boolean): String =
      when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
          if (isEnglish) "Microphone permission is required for voice commands."
          else "ভয়েস কমান্ডের জন্য মাইক্রোফোন পারমিশন প্রয়োজন, স্যার।"
        SpeechRecognizer.ERROR_NO_MATCH ->
          if (isEnglish) "No speech detected. Please speak clearly."
          else "কোনো কথা স্পষ্ট শোনা যায়নি, স্যার।"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
          if (isEnglish) "Speech timed out while waiting for voice input."
          else "কথা বলার সময় শেষ হয়েছে, স্যার।"
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
          if (isEnglish) "Speech recognizer network unavailable."
          else "ভয়েস রেকগনিশনের জন্য নেটওয়ার্ক সংযোগ পাওয়া যায়নি।"
        SpeechRecognizer.ERROR_AUDIO ->
          if (isEnglish) "Audio recording error."
          else "অডিও গ্রহণে সমস্যা হয়েছে, স্যার।"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
          if (isEnglish) "Speech recognizer is busy; pausing briefly."
          else "ভয়েস রেকগনিশন সার্ভিস ব্যস্ত; কিছুক্ষণ বিরতি দেওয়া হচ্ছে।"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
          if (isEnglish) "Speech recognition service disconnected."
          else "ভয়েস রেকগনিশন সার্ভিস বিচ্ছিন্ন হয়েছে।"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
          if (isEnglish) "Selected speech language pack is unavailable (code $error)."
          else "নির্বাচিত ভাষা প্যাক পাওয়া যায়নি (কোড $error)।"
        else ->
          if (isEnglish) "Speech recognition unavailable (code $error)."
          else "ভয়েস রেকগনিশন সমস্যা হয়েছে (কোড $error)।"
      }

    fun buildSpeechIntent(
      languageMode: SpeechLanguageMode,
      preferOffline: Boolean = false,
    ): Intent {
      val primaryLang = resolvePrimaryLanguageTag(languageMode)
      return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(
          RecognizerIntent.EXTRA_LANGUAGE_MODEL,
          RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
        )
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, primaryLang)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, primaryLang)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2200L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
        // Always include bn-BD, bn-IN, and en-US hints so Bengali-English mixed speech works reliably
        val additional =
          when (languageMode) {
            SpeechLanguageMode.BENGALI,
            SpeechLanguageMode.AUTO -> arrayOf("bn-BD", "bn-IN", "en-US")
            SpeechLanguageMode.ENGLISH -> arrayOf("en-US", "bn-BD")
          }
        putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", additional)
      }
    }

    /**
     * When the recognizer returns multiple n-best hypotheses in Bengali-first mode,
     * prefer a non-empty hypothesis containing Bengali script or clean mixed text.
     */
    fun pickBestRecognitionCandidate(
      candidates: List<String>,
      languageMode: SpeechLanguageMode,
    ): String {
      val clean = candidates.map { it.trim() }.filter { it.isNotEmpty() }
      if (clean.isEmpty()) return ""
      if (languageMode == SpeechLanguageMode.BENGALI || languageMode == SpeechLanguageMode.AUTO) {
        val bengaliFirst = clean.firstOrNull { c -> c.any { ch -> ch in '\u0980'..'\u09FF' } }
        if (bengaliFirst != null) return bengaliFirst
      }
      return clean.first()
    }

    /**
     * Splits long ChatGPT-style AI replies into clean sentence-aligned chunks
     * under Android TextToSpeech.getMaxSpeechInputLength() so long Bengali answers
     * never get clipped mid-word or rejected by TTS engines.
     */
    fun splitIntoSpeechChunks(text: String, maxLen: Int = 1800): List<String> {
      val clean = text.trim()
      if (clean.isEmpty()) return emptyList()
      val safeMax = maxLen.coerceAtLeast(120)
      if (clean.length <= safeMax) return listOf(clean)

      val chunks = mutableListOf<String>()
      var start = 0
      while (start < clean.length) {
        val endLimit = (start + safeMax).coerceAtMost(clean.length)
        if (endLimit == clean.length) {
          val tail = clean.substring(start).trim()
          if (tail.isNotEmpty()) chunks.add(tail)
          break
        }
        val window = clean.substring(start, endLimit)
        val sentenceSplit = window.lastIndexOfAny(charArrayOf('।', '.', '?', '!', '\n'))
        val splitOffset =
          if (sentenceSplit >= safeMax / 3) {
            sentenceSplit + 1
          } else {
            val spaceSplit = window.lastIndexOf(' ')
            if (spaceSplit >= safeMax / 4) spaceSplit + 1 else window.length
          }
        val piece = clean.substring(start, start + splitOffset).trim()
        if (piece.isNotEmpty()) chunks.add(piece)
        start += splitOffset
        while (start < clean.length && clean[start].isWhitespace()) start++
      }
      return chunks
    }
  }
}
