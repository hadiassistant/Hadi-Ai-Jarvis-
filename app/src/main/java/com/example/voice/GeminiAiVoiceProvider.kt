package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.example.audio.JarvisSpeechEngine
import com.example.model.DEFAULT_GEMINI_FEMALE_VOICE_NAME
import com.example.model.DEFAULT_GEMINI_MALE_VOICE_NAME
import com.example.model.EmotionalSpeechStyle
import com.example.model.VoiceGender
import com.example.model.VoiceProviderKind
import com.example.service.VoicePipelineDiagnostics
import com.example.service.VoicePipelineState
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.sin

private const val TAG = "GeminiAiVoiceProvider"
const val GEMINI_TTS_MODEL_ID = "gemini-3.1-flash-tts-preview"
private const val SYNTHESIS_TIMEOUT_MS = 28_000L
private const val DEFAULT_TTS_SAMPLE_RATE_HZ = 24_000
private const val TTS_CHUNK_MAX_CHARS = 420

data class SynthesizedAudioClip(
  val audioBytes: ByteArray,
  val mimeType: String,
)

/**
 * Automatic, generic, licensed neural AI Voice provider backed by Firebase AI Logic
 * (`Firebase.ai`, model: `gemini-3.1-flash-tts-preview`).
 *
 * Guarantees:
 * - No private API key hardcoded in APK; relies strictly on existing Firebase App Check attestation.
 * - Uses generic prebuilt Gemini voices (default Female: "Aoede") — never imitates celebrities
 *   or real individuals, and preserves the owner's custom Male (`101.mp3`) slot untouched.
 * - Preserves the exact same locked voice name across Bengali (`bn-BD`), English (`en-US`),
 *   and mixed-language sentences.
 * - Splits long answers and stories into sentence-aligned chunks and plays them sequentially
 *   with single-chunk look-ahead prefetching so long replies NEVER cut off mid-sentence.
 * - Holds Echo Guard (`onSpeakingChanged(true)`) continuously across all chunks until the final
 *   chunk completes or playback is interrupted, then cleanly emits `onSpeakingChanged(false)`.
 * - ZERO fallback to Android Default TTS, Google system TTS, or unrelated voices.
 */
class GeminiAiVoiceProvider(
  private val context: Context,
  private val femaleVoiceNameProvider: () -> String = { DEFAULT_GEMINI_FEMALE_VOICE_NAME },
  private val maleVoiceNameProvider: () -> String = { DEFAULT_GEMINI_MALE_VOICE_NAME },
  private val onSpeakingChanged: (Boolean) -> Unit,
  private val onAmplitudeChanged: (Float) -> Unit = {},
  private val synthesizerOverride: (suspend (prompt: String, voiceName: String, languageTag: String) -> SynthesizedAudioClip)? = null,
  private val chunkPlayerOverride: (suspend (bytes: ByteArray, extension: String, volume: Float) -> Boolean)? = null,
) : VoiceProvider {
  override val kind: VoiceProviderKind = VoiceProviderKind.GEMINI_AI_VOICE
  override val speechRecognition: SpeechRecognitionProvider? = null

  private val playerLock = Any()
  @Volatile private var activePlayer: MediaPlayer? = null
  @Volatile private var activeTempFile: File? = null
  @Volatile private var interrupted: Boolean = false
  @Volatile private var isCurrentlySpeaking: Boolean = false
  private val activeGenerationToken = java.util.concurrent.atomic.AtomicLong(0L)
  private val modelCache = ConcurrentHashMap<String, GenerativeModel>()

  @OptIn(PublicPreviewAPI::class)
  private fun getOrCreateTtsModel(voiceName: String, languageTag: String): GenerativeModel {
    val cleanVoice = voiceName.trim().ifBlank { DEFAULT_GEMINI_FEMALE_VOICE_NAME }
    val cleanLang = normalizeTtsLanguageCode(languageTag)
    val cacheKey = "$cleanVoice|$cleanLang"
    return modelCache.getOrPut(cacheKey) {
      Firebase.ai.generativeModel(
        modelName = GEMINI_TTS_MODEL_ID,
        generationConfig =
          generationConfig {
            responseModalities = listOf(ResponseModality.AUDIO)
            speechConfig =
              SpeechConfig(
                voice = Voice(cleanVoice),
                languageCode = cleanLang,
              )
          },
      )
    }
  }

  private suspend fun synthesizeChunk(
    chunkText: String,
    emotion: EmotionalSpeechStyle,
    voiceName: String,
    languageTag: String,
  ): SynthesizedAudioClip {
    val prompt = buildPromptForEmotion(chunkText, emotion, languageTag)
    val override = synthesizerOverride
    if (override != null) {
      return withTimeout(SYNTHESIS_TIMEOUT_MS) {
        override(prompt, voiceName, languageTag)
      }
    }
    return withTimeout(SYNTHESIS_TIMEOUT_MS) {
      val model = getOrCreateTtsModel(voiceName, languageTag)
      val response = model.generateContent(prompt)
      val audioPart =
        response.inlineDataParts.firstOrNull { part ->
          part.inlineData.isNotEmpty() &&
            (part.mimeType.startsWith("audio/", ignoreCase = true) || part.mimeType.isBlank())
        } ?: response.inlineDataParts.firstOrNull { it.inlineData.isNotEmpty() }
          ?: throw IllegalStateException("EMPTY_AUDIO_RESPONSE")
      SynthesizedAudioClip(
        audioBytes = audioPart.inlineData,
        mimeType = audioPart.mimeType.ifBlank { "audio/L16;rate=$DEFAULT_TTS_SAMPLE_RATE_HZ" },
      )
    }
  }

  override val speechSynthesis: SpeechSynthesisProvider =
    object : SpeechSynthesisProvider {
      override val kind: VoiceProviderKind = VoiceProviderKind.GEMINI_AI_VOICE
      override val supportsRealTimeStreaming: Boolean = false

      override suspend fun synthesizeAndPlay(request: SynthesisRequest): SynthesisOutcome =
        withContext(Dispatchers.IO) {
          val myToken = activeGenerationToken.incrementAndGet()
          interrupted = false

          val lockedVoiceName =
            resolveVoiceName(
              gender = request.profile.gender,
              femaleVoiceName = femaleVoiceNameProvider(),
              maleVoiceName = maleVoiceNameProvider(),
            )
          val effectiveLangTag =
            normalizeTtsLanguageCode(
              request.languageTag.ifBlank { request.profile.languageTag },
            )
          val chunks = JarvisSpeechEngine.splitIntoSpeechChunks(request.text, maxLen = TTS_CHUNK_MAX_CHARS)
          if (chunks.isEmpty()) {
            VoicePipelineDiagnostics.updateAoedeStatus("SKIPPED: EMPTY_TEXT ($lockedVoiceName)")
            VoicePipelineDiagnostics.record(
              VoicePipelineState.VOICE_PIPELINE_ERROR,
              "TTS skipped: empty text for voice $lockedVoiceName.",
            )
            return@withContext SynthesisOutcome.Failed(
              providerId = kind.providerId,
              reasonCode = "EMPTY_TEXT",
              preservedVoiceId = lockedVoiceName,
              errorMessage = "বলার মতো কোনো টেক্সট পাওয়া যায়নি।",
              isTransient = false,
            )
          }

          VoicePipelineDiagnostics.updateAoedeStatus("SYNTHESIZING ($lockedVoiceName, $effectiveLangTag, ${chunks.size} part(s))")
          VoicePipelineDiagnostics.record(
            VoicePipelineState.TTS_SYNTHESIS_STARTED,
            "voice=$lockedVoiceName lang=$effectiveLangTag chunks=${chunks.size}",
          )
          var startedSpeaking = false
          var lastChunkPlayed = 0
          var playbackFailed = false

          try {
            coroutineScope {
              var currentDeferred: Deferred<SynthesizedAudioClip>? =
                async {
                  synthesizeChunk(
                    chunkText = chunks[0],
                    emotion = request.emotion,
                    voiceName = lockedVoiceName,
                    languageTag = effectiveLangTag,
                  )
                }

              for (index in chunks.indices) {
                if (interrupted || activeGenerationToken.get() != myToken) {
                  currentDeferred?.cancel()
                  return@coroutineScope
                }

                val clip =
                  try {
                    currentDeferred!!.await()
                  } catch (e: CancellationException) {
                    throw e
                  }

                if (interrupted || activeGenerationToken.get() != myToken) {
                  return@coroutineScope
                }

                if (clip.audioBytes.size < 64) {
                  throw IllegalStateException("EMPTY_AUDIO_RESPONSE")
                }

                // Prefetch ONLY the immediately next chunk while playing the current chunk
                // to eliminate audible gaps in long stories and explanations.
                val nextDeferred: Deferred<SynthesizedAudioClip>? =
                  if (index + 1 < chunks.size && !interrupted && activeGenerationToken.get() == myToken) {
                    async {
                      synthesizeChunk(
                        chunkText = chunks[index + 1],
                        emotion = request.emotion,
                        voiceName = lockedVoiceName,
                        languageTag = effectiveLangTag,
                      )
                    }
                  } else {
                    null
                  }

                if (!startedSpeaking) {
                  startedSpeaking = true
                  isCurrentlySpeaking = true
                  onSpeakingChanged(true)
                }

                val playableWav = preparePlayableAudioBytes(clip.audioBytes, clip.mimeType)
                val ext = if ("mpeg" in clip.mimeType.lowercase() || "mp3" in clip.mimeType.lowercase()) "mp3" else "wav"

                val completed =
                  playChunkAndAwaitCompletion(
                    bytes = playableWav,
                    extension = ext,
                    volume = request.volume,
                    generationToken = myToken,
                    scope = this,
                  )
                currentDeferred = nextDeferred

                if (!completed) {
                  nextDeferred?.cancel()
                  if (!interrupted && activeGenerationToken.get() == myToken) {
                    playbackFailed = true
                  }
                  break
                }
                lastChunkPlayed = index + 1
                if (interrupted || activeGenerationToken.get() != myToken) {
                  nextDeferred?.cancel()
                  break
                }
              }
            }

            if (interrupted || activeGenerationToken.get() != myToken) {
              VoicePipelineDiagnostics.updateAoedeStatus("INTERRUPTED ($lastChunkPlayed/${chunks.size})")
              VoicePipelineDiagnostics.record(
                VoicePipelineState.VOICE_PIPELINE_ERROR,
                "TTS interrupted ($lastChunkPlayed/${chunks.size} chunks played).",
              )
              return@withContext SynthesisOutcome.Failed(
                providerId = kind.providerId,
                reasonCode = "INTERRUPTED",
                preservedVoiceId = lockedVoiceName,
                errorMessage = "ভয়েস আউটপুট থামানো হয়েছে।",
                isTransient = true,
              )
            }

            if (playbackFailed || lastChunkPlayed < chunks.size) {
              val preferBn = !effectiveLangTag.startsWith("en", ignoreCase = true)
              val msg =
                if (preferBn) {
                  "তৈরিকৃত AI অডিও প্লেব্যাক ব্যর্থ হয়েছে (${lastChunkPlayed}/${chunks.size} অংশ সম্পন্ন)। কোনো Android Default ভয়েস ব্যবহার করা হয়নি।"
                } else {
                  "Synthesized AI audio playback failed (${lastChunkPlayed}/${chunks.size} parts completed). No Android Default TTS fallback was used."
                }
              VoicePipelineDiagnostics.updateAoedeStatus("PLAYBACK_ERROR ($lastChunkPlayed/${chunks.size})")
              VoicePipelineDiagnostics.record(
                VoicePipelineState.VOICE_PIPELINE_ERROR,
                "PLAYBACK_ERROR ($lastChunkPlayed/${chunks.size} chunks, voice=$lockedVoiceName)",
              )
              return@withContext SynthesisOutcome.Failed(
                providerId = kind.providerId,
                reasonCode = "PLAYBACK_ERROR",
                preservedVoiceId = lockedVoiceName,
                errorMessage = msg,
                isTransient = true,
              )
            }

            VoicePipelineDiagnostics.updateAoedeStatus("COMPLETED ($lockedVoiceName, $lastChunkPlayed/${chunks.size})")
            VoicePipelineDiagnostics.record(
              VoicePipelineState.AUDIO_PLAYBACK_COMPLETED,
              "voice=$lockedVoiceName parts=$lastChunkPlayed/${chunks.size}",
            )
            val genderLabel = if (request.profile.gender == VoiceGender.FEMALE) "Female" else "Male"
            SynthesisOutcome.Started(
              providerId = kind.providerId,
              usedVoiceId = lockedVoiceName,
              streamed = false,
              detail = "Gemini AI $genderLabel Voice ($lockedVoiceName) • $GEMINI_TTS_MODEL_ID • $effectiveLangTag • ${lastChunkPlayed}/${chunks.size} part(s)",
            )
          } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            VoicePipelineDiagnostics.updateAoedeStatus("CANCELLED ($lastChunkPlayed/${chunks.size})")
            VoicePipelineDiagnostics.record(
              VoicePipelineState.VOICE_PIPELINE_ERROR,
              "TTS coroutine cancelled ($lastChunkPlayed/${chunks.size}).",
            )
            SynthesisOutcome.Failed(
              providerId = kind.providerId,
              reasonCode = "INTERRUPTED",
              preservedVoiceId = lockedVoiceName,
              errorMessage = "ভয়েস আউটপুট থামানো হয়েছে।",
              isTransient = true,
            )
          } catch (e: Throwable) {
            val preferBn = !effectiveLangTag.startsWith("en", ignoreCase = true)
            val (code, message, transient) = classifyTtsError(e, preferBn)
            Log.w(TAG, "Gemini AI TTS failed [$code]: ${e.message}", e)
            VoicePipelineDiagnostics.updateAoedeStatus("ERROR [$code]: ${e.message?.take(60) ?: "unknown"}")
            VoicePipelineDiagnostics.record(
              VoicePipelineState.VOICE_PIPELINE_ERROR,
              "TTS failure [$code]: ${e.message?.take(120) ?: "unknown"}",
            )
            SynthesisOutcome.Failed(
              providerId = kind.providerId,
              reasonCode = code,
              preservedVoiceId = lockedVoiceName,
              errorMessage = message,
              isTransient = transient,
            )
          } finally {
            if (activeGenerationToken.get() == myToken) {
              stopPlaybackInternal(notifySpeakingEnded = startedSpeaking)
            }
          }
        }

      override fun stop() {
        val wasSpeaking = isCurrentlySpeaking
        interrupted = true
        activeGenerationToken.incrementAndGet()
        stopPlaybackInternal(notifySpeakingEnded = wasSpeaking)
      }
    }

  override suspend fun healthCheck(): Pair<Boolean, String> {
    val femaleVoice = femaleVoiceNameProvider().trim().ifBlank { DEFAULT_GEMINI_FEMALE_VOICE_NAME }
    return true to
      "Firebase AI Logic • $GEMINI_TTS_MODEL_ID কনফিগার্ড • Automatic Female Voice: $femaleVoice (লাইভ অডিও প্লেব্যাক ডিভাইসে যাচাইযোগ্য; API Key/Proxy ছাড়াই App Check-এ সংযুক্ত; কোনো Android Default TTS fallback নেই)"
  }

  private suspend fun playChunkAndAwaitCompletion(
    bytes: ByteArray,
    extension: String,
    volume: Float,
    generationToken: Long,
    scope: CoroutineScope,
  ): Boolean {
    if (interrupted || activeGenerationToken.get() != generationToken) return false
    chunkPlayerOverride?.let { overridePlayer ->
      return try {
        VoicePipelineDiagnostics.record(
          VoicePipelineState.AUDIO_PLAYBACK_STARTED,
          "override_player ext=$extension bytes=${bytes.size}",
        )
        overridePlayer(bytes, extension, volume)
      } catch (e: Throwable) {
        Log.w(TAG, "Injected chunk player failed: ${e.message}", e)
        VoicePipelineDiagnostics.record(
          VoicePipelineState.VOICE_PIPELINE_ERROR,
          "Injected chunk player threw: ${e.message?.take(120) ?: "unknown"}",
        )
        false
      }
    }

    val tmp = File(context.cacheDir, "jarvis_gemini_tts_${UUID.randomUUID()}.$extension")
    tmp.writeBytes(bytes)

    var pulseJob: Job? = null
    return try {
      suspendCancellableCoroutine<Boolean> { cont ->
        val resumed = AtomicBoolean(false)
        fun finish(ok: Boolean) {
          if (resumed.compareAndSet(false, true)) {
            pulseJob?.cancel()
            releasePlayerAndFile(expectedTemp = tmp)
            if (cont.isActive) cont.resume(ok)
          }
        }

        val mp = MediaPlayer()
        try {
          mp.setAudioAttributes(
            AudioAttributes.Builder()
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .setUsage(AudioAttributes.USAGE_ASSISTANT)
              .build()
          )
          mp.setDataSource(tmp.absolutePath)
          val clamped = volume.coerceIn(0.05f, 1.0f)
          mp.setVolume(clamped, clamped)
          mp.setOnCompletionListener {
            finish(ok = true)
          }
          mp.setOnErrorListener { _, what, extra ->
            Log.w(TAG, "MediaPlayer error during Gemini TTS chunk (what=$what, extra=$extra)")
            VoicePipelineDiagnostics.updateAoedeStatus("MEDIAPLAYER_ERROR (what=$what, extra=$extra)")
            finish(ok = false)
            true
          }
          mp.prepare()

          synchronized(playerLock) {
            if (interrupted || activeGenerationToken.get() != generationToken) {
              try {
                mp.release()
              } catch (_: Throwable) {
              }
              deleteTempFileQuietly(tmp)
              if (resumed.compareAndSet(false, true) && cont.isActive) {
                cont.resume(false)
              }
              return@suspendCancellableCoroutine
            }
            activePlayer = mp
            activeTempFile = tmp
            mp.start()
            VoicePipelineDiagnostics.updateAoedeStatus("PLAYING (MediaPlayer ${bytes.size}B)")
            VoicePipelineDiagnostics.record(
              VoicePipelineState.AUDIO_PLAYBACK_STARTED,
              "MediaPlayer started ext=$extension bytes=${bytes.size}",
            )
          }

          pulseJob =
            scope.launch(Dispatchers.Default) {
              var tick = 0
              while (isActive && !interrupted && activeGenerationToken.get() == generationToken) {
                val amp = (0.38f + 0.34f * kotlin.math.abs(sin(tick * 0.45f))).coerceIn(0.2f, 0.85f)
                onAmplitudeChanged(amp)
                tick++
                delay(90L)
              }
            }

          cont.invokeOnCancellation {
            pulseJob.cancel()
            finish(ok = false)
          }
        } catch (e: Throwable) {
          try {
            mp.release()
          } catch (_: Throwable) {
          }
          deleteTempFileQuietly(tmp)
          pulseJob?.cancel()
          if (resumed.compareAndSet(false, true) && cont.isActive) {
            cont.resume(false)
          }
        }
      }
    } finally {
      pulseJob?.cancel()
      releasePlayerAndFile(expectedTemp = tmp)
    }
  }

  private fun stopPlaybackInternal(notifySpeakingEnded: Boolean) {
    val player: MediaPlayer?
    val tempFile: File?
    synchronized(playerLock) {
      player = activePlayer
      tempFile = activeTempFile
      activePlayer = null
      activeTempFile = null
      isCurrentlySpeaking = false
    }
    if (player != null) {
      try {
        if (player.isPlaying) player.stop()
      } catch (_: Throwable) {
      }
      try {
        player.release()
      } catch (_: Throwable) {
      }
    }
    deleteTempFileQuietly(tempFile)
    onAmplitudeChanged(0f)
    if (notifySpeakingEnded) {
      onSpeakingChanged(false)
    }
  }

  private fun releasePlayerAndFile(expectedTemp: File) {
    val player: MediaPlayer?
    var fileToDelete: File? = expectedTemp
    synchronized(playerLock) {
      if (activeTempFile === expectedTemp) {
        player = activePlayer
        fileToDelete = activeTempFile
        activePlayer = null
        activeTempFile = null
      } else {
        player = null
      }
    }
    if (player != null) {
      try {
        if (player.isPlaying) player.stop()
      } catch (_: Throwable) {
      }
      try {
        player.release()
      } catch (_: Throwable) {
      }
    }
    deleteTempFileQuietly(fileToDelete)
  }

  private fun deleteTempFileQuietly(file: File?) {
    if (file == null) return
    try {
      if (file.exists()) file.delete()
    } catch (_: Throwable) {
    }
  }

  companion object {
    fun resolveVoiceName(
      gender: VoiceGender,
      femaleVoiceName: String,
      maleVoiceName: String,
    ): String =
      if (gender == VoiceGender.FEMALE) {
        femaleVoiceName.trim().ifBlank { DEFAULT_GEMINI_FEMALE_VOICE_NAME }
      } else {
        maleVoiceName.trim().ifBlank { DEFAULT_GEMINI_MALE_VOICE_NAME }
      }

    fun normalizeTtsLanguageCode(rawTag: String): String {
      val clean = rawTag.trim().lowercase()
      return when {
        clean.startsWith("en") -> "en-US"
        clean.startsWith("bn-in") -> "bn-IN"
        else -> "bn-BD"
      }
    }

    /**
     * Shapes a clean, expressive TTS prompt without modifying factual content or
     * injecting instructions that could be read aloud literally.
     */
    fun buildPromptForEmotion(
      text: String,
      emotion: EmotionalSpeechStyle,
      languageTag: String,
    ): String {
      val clean =
        text
          .replace(Regex("""\*\*(.*?)\*\*"""), "$1")
          .replace(Regex("""\*(.*?)\*"""), "$1")
          .replace(Regex("""`(.*?)`"""), "$1")
          .replace(Regex("""(?m)^#{1,6}\s+"""), "")
          .replace(Regex("""(?m)^\s*[-•*]\s+"""), "")
          .trim()
      val styleTag =
        when (emotion) {
          EmotionalSpeechStyle.HAPPY, EmotionalSpeechStyle.EXCITED -> "[cheerful]"
          EmotionalSpeechStyle.EMPATHY, EmotionalSpeechStyle.COMFORTING, EmotionalSpeechStyle.SADNESS -> "[gentle]"
          EmotionalSpeechStyle.CALM, EmotionalSpeechStyle.SERIOUS -> "[calm]"
          EmotionalSpeechStyle.ROMANTIC -> "[warm]"
          EmotionalSpeechStyle.PLAYFUL_TEASING, EmotionalSpeechStyle.AMUSED, EmotionalSpeechStyle.GENTLE_LAUGHTER -> "[warm]"
          else -> "[warm]"
        }
      val langHint = if (languageTag.startsWith("en", ignoreCase = true)) "English" else "Bengali"
      return "Read the following $langHint text aloud naturally with clear pronunciation and smooth sentence pauses. Do not add extra words:\n$styleTag $clean"
    }

    fun parseSampleRateFromMime(mimeType: String): Int {
      val match = Regex("""rate=(\d{4,6})""", RegexOption.IGNORE_CASE).find(mimeType)
      return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8_000, 48_000)
        ?: DEFAULT_TTS_SAMPLE_RATE_HZ
    }

    /**
     * If bytes are already WAV (RIFF/WAVE) or MP3, returns them untouched.
     * Otherwise wraps raw 16-bit mono little-endian PCM into a valid 44-byte RIFF/WAVE container.
     */
    fun preparePlayableAudioBytes(rawBytes: ByteArray, mimeType: String): ByteArray {
      val lowerMime = mimeType.lowercase()
      if ("mpeg" in lowerMime || "mp3" in lowerMime || isRiffWave(rawBytes)) {
        return rawBytes
      }
      val sampleRate = parseSampleRateFromMime(mimeType)
      return wrapPcm16MonoAsWav(rawBytes, sampleRateHz = sampleRate)
    }

    fun isRiffWave(bytes: ByteArray): Boolean =
      bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() &&
        bytes[9] == 'A'.code.toByte() &&
        bytes[10] == 'V'.code.toByte() &&
        bytes[11] == 'E'.code.toByte()

    fun wrapPcm16MonoAsWav(
      pcmBytes: ByteArray,
      sampleRateHz: Int = DEFAULT_TTS_SAMPLE_RATE_HZ,
      channels: Int = 1,
      bitsPerSample: Int = 16,
    ): ByteArray {
      if (isRiffWave(pcmBytes)) return pcmBytes
      val byteRate = sampleRateHz * channels * bitsPerSample / 8
      val blockAlign = channels * bitsPerSample / 8
      val dataSize = pcmBytes.size
      val totalSize = 36 + dataSize

      val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
      header.put("RIFF".toByteArray(Charsets.US_ASCII))
      header.putInt(totalSize)
      header.put("WAVE".toByteArray(Charsets.US_ASCII))
      header.put("fmt ".toByteArray(Charsets.US_ASCII))
      header.putInt(16) // PCM chunk size
      header.putShort(1.toShort()) // AudioFormat = 1 (PCM)
      header.putShort(channels.toShort())
      header.putInt(sampleRateHz)
      header.putInt(byteRate)
      header.putShort(blockAlign.toShort())
      header.putShort(bitsPerSample.toShort())
      header.put("data".toByteArray(Charsets.US_ASCII))
      header.putInt(dataSize)

      return ByteArray(44 + dataSize).also { out ->
        header.array().copyInto(out, destinationOffset = 0)
        pcmBytes.copyInto(out, destinationOffset = 44)
      }
    }

    fun classifyTtsError(e: Throwable, preferBengali: Boolean): Triple<String, String, Boolean> {
      val lower = e.message.orEmpty().lowercase()
      val root = generateSequence(e) { it.cause }.toList()
      val isUnknownHost = root.any { it is UnknownHostException }
      val isTimeout =
        root.any { it is SocketTimeoutException || it is TimeoutCancellationException || it is RequestTimeoutException }
      val isIo = root.any { it is IOException }

      return when {
        "empty_audio_response" in lower ->
          Triple(
            "EMPTY_AUDIO",
            if (preferBengali) "Gemini AI ভয়েস সার্ভার থেকে খালি অডিও পাওয়া গেছে। কোনো Default Android ভয়েস ব্যবহার করা হয়নি।"
            else "Gemini AI TTS returned empty audio. No Android default voice was used.",
            true,
          )
        e is QuotaExceededException || "429" in lower || "quota" in lower || "resource_exhausted" in lower ->
          Triple(
            "QUOTA_EXCEEDED",
            if (preferBengali) "Gemini AI ভয়েস কোটা বা রেট সীমা সাময়িকভাবে পূর্ণ হয়েছে (HTTP 429)। কিছুক্ষণ পর আবার চেষ্টা করুন।"
            else "Gemini AI TTS quota or rate limit exceeded (HTTP 429). Please retry shortly.",
            true,
          )
        "app check" in lower || "403" in lower || "401" in lower || "permission_denied" in lower ->
          Triple(
            "APP_CHECK_OR_AUTH",
            if (preferBengali) "Firebase App Check বা অনুমোদন যাচাই ব্যর্থ হয়েছে (401/403)। কোনো Default Android ভয়েস ব্যবহার করা হয়নি।"
            else "Firebase App Check or authorization rejected the TTS request (401/403).",
            false,
          )
        "404" in lower || "not found" in lower || "not supported" in lower ->
          Triple(
            "MODEL_UNAVAILABLE",
            if (preferBengali) "নির্বাচিত Gemini TTS মডেল ($GEMINI_TTS_MODEL_ID) বর্তমানে পাওয়া যাচ্ছে না। কোনো Default Android ভয়েস ব্যবহার করা হয়নি।"
            else "Gemini TTS model ($GEMINI_TTS_MODEL_ID) is currently unavailable. No Android default voice was used.",
            false,
          )
        isTimeout || "timed out" in lower || "deadline exceeded" in lower ->
          Triple(
            "TIMEOUT",
            if (preferBengali) "Gemini AI ভয়েস তৈরি হতে নির্ধারিত সময় শেষ হয়েছে। ইন্টারনেট পরীক্ষা করে আবার চেষ্টা করুন।"
            else "Gemini AI TTS request timed out. Please check your connection and retry.",
            true,
          )
        isUnknownHost || isIo || "network" in lower || "unable to resolve host" in lower ->
          Triple(
            "OFFLINE",
            if (preferBengali) "ইন্টারনেট বা Firebase সার্ভারের সাথে সংযোগ নেই—AI ভয়েস তৈরি করা যায়নি। কোনো Default Android ভয়েস ব্যবহার করা হয়নি।"
            else "Network unavailable for Gemini AI TTS. No Android default voice was used.",
            true,
          )
        else ->
          Triple(
            "TTS_ERROR",
            if (preferBengali) "AI ভয়েস প্লেব্যাকে ত্রুটি হয়েছে (${e.message?.take(80) ?: "Unknown"})। কোনো Default Android ভয়েস ব্যবহার করা হয়নি।"
            else "Gemini AI TTS failed (${e.message?.take(80) ?: "Unknown"}). No Android default voice was used.",
            true,
          )
      }
    }
  }
}
