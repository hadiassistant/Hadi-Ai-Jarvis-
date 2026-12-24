package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.example.model.VoiceGender
import com.example.model.VoiceProviderKind
import com.example.model.isValidAuthorizedVoiceId
import com.example.audio.JarvisSpeechEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

private const val TAG = "ElevenLabsProxyVoice"

/**
 * Strict authorized-voice synthesis client connecting ONLY to a user-hosted HTTPS backend
 * proxy (see `/voice-proxy/`).
 *
 * Security & Voice Integrity Guarantees:
 * - Private provider API keys (ELEVENLABS_API_KEY) remain strictly server-side.
 * - Rejects empty or placeholder voice IDs before making any network call.
 * - Supports real-time chunked streaming (`POST /tts/stream`) and standard (`POST /tts`)
 *   using the exact SAME locked `voiceId`.
 * - Cancels in-flight network requests and audio playback immediately on user interruption.
 * - NEVER falls back to Android Default TTS, Google TTS, or any third-party voice.
 */
class ElevenLabsProxyVoiceProvider(
  private val context: Context,
  private val providerKindProvider: () -> VoiceProviderKind = { VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY },
  private val proxyBaseUrlProvider: () -> String,
  private val clientAuthTokenProvider: () -> String = { "" },
  private val onSpeakingChanged: (Boolean) -> Unit,
  private val onAmplitudeChanged: (Float) -> Unit = {},
) : VoiceProvider {
  override val kind: VoiceProviderKind
    get() = providerKindProvider()
  override val speechRecognition: SpeechRecognitionProvider? = null

  private val client =
    OkHttpClient.Builder()
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(35, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .build()

  private val playerLock = Any()
  @Volatile private var activePlayer: MediaPlayer? = null
  @Volatile private var activeTempFile: File? = null
  @Volatile private var activeCall: Call? = null
  @Volatile private var interrupted: Boolean = false

  override val speechSynthesis: SpeechSynthesisProvider =
    object : SpeechSynthesisProvider {
      override val kind: VoiceProviderKind
        get() = providerKindProvider()
      override val supportsRealTimeStreaming: Boolean = true

      override suspend fun synthesizeAndPlay(request: SynthesisRequest): SynthesisOutcome =
        withContext(Dispatchers.IO) {
          interrupted = false
          val genderBn = if (request.profile.gender == VoiceGender.MALE) "পুরুষ" else "নারী"

          // 1. Reject empty or placeholder Voice IDs strictly
          if (!isValidAuthorizedVoiceId(request.profile.voiceId)) {
            return@withContext SynthesisOutcome.Failed(
              providerId = kind.providerId,
              reasonCode = "VOICE_NOT_ENROLLED",
              preservedVoiceId = request.profile.voiceId,
              errorMessage =
                "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। ($genderBn ভয়েসের বাস্তব Voice Model ID এখনো তৈরি/লক করা হয়নি।)",
              isTransient = false,
            )
          }

          // 2. Enforce strict HTTPS proxy URL (zero hardcoded API keys in APK, no userInfo)
          val baseUrl = proxyBaseUrlProvider().trim().trimEnd('/')
          if (!isValidHttpsProxyUrl(baseUrl)) {
            return@withContext SynthesisOutcome.Failed(
              providerId = kind.providerId,
              reasonCode = "PROXY_UNCONFIGURED",
              preservedVoiceId = request.profile.voiceId,
              errorMessage =
                "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। (বৈধ HTTPS ভয়েস প্রক্সি URL সেট করা নেই।)",
              isTransient = false,
            )
          }

          val effectiveLangTag = request.languageTag.ifBlank { request.profile.languageTag }.ifBlank { "bn-BD" }
          val chunks = JarvisSpeechEngine.splitIntoSpeechChunks(request.text, maxLen = 900)
          if (chunks.isEmpty()) {
            return@withContext SynthesisOutcome.Failed(
              providerId = kind.providerId,
              reasonCode = "EMPTY_TEXT",
              preservedVoiceId = request.profile.voiceId,
              errorMessage = "বলার মতো কোনো টেক্সট পাওয়া যায়নি।",
              isTransient = false,
            )
          }

          var startedSpeaking = false
          var usedStreamEndpoint = false
          var lastError = ""
          var transient = true

          try {
            for (chunkText in chunks) {
              if (interrupted) {
                return@withContext SynthesisOutcome.Failed(
                  providerId = kind.providerId,
                  reasonCode = "INTERRUPTED",
                  preservedVoiceId = request.profile.voiceId,
                  errorMessage = "ব্যবহারকারী কথা বলায় ভয়েস আউটপুট থামানো হয়েছে।",
                  isTransient = true,
                )
              }

              val payload =
                JSONObject().apply {
                  put("profileId", request.profile.profileId)
                  put("gender", request.profile.gender.name)
                  put("voiceId", request.profile.voiceId.trim())
                  put("modelId", request.profile.modelId.ifBlank { "eleven_multilingual_v2" })
                  put("text", chunkText)
                  put("ssml", if (chunks.size == 1) request.ssml else chunkText)
                  put("languageTag", effectiveLangTag)
                  put("emotion", request.emotion.name)
                  put("stability", request.emotion.elevenLabsStability.toDouble())
                  put("similarityBoost", 0.88)
                  put("style", request.emotion.elevenLabsStyle.toDouble())
                  put("speed", request.speedMultiplier.coerceIn(0.7f, 1.2f).toDouble())
                }
              val reqBody =
                payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

              val endpoints = listOf("$baseUrl/tts/stream" to true, "$baseUrl/tts" to false)
              var chunkPlayed = false

              for ((endpoint, isStreamEndpoint) in endpoints) {
                if (interrupted) {
                  return@withContext SynthesisOutcome.Failed(
                    providerId = kind.providerId,
                    reasonCode = "INTERRUPTED",
                    preservedVoiceId = request.profile.voiceId,
                    errorMessage = "ব্যবহারকারী কথা বলায় ভয়েস আউটপুট থামানো হয়েছে।",
                    isTransient = true,
                  )
                }

                val reqBuilder =
                  Request.Builder()
                    .url(endpoint)
                    .post(reqBody)
                    .header("Accept", "audio/mpeg, audio/wav")
                    .header("X-Jarvis-Voice-Strict", "true")
                    .header("X-Jarvis-Profile-Id", request.profile.profileId)
                val authToken = clientAuthTokenProvider().trim()
                if (authToken.isNotEmpty()) {
                  reqBuilder.header("Authorization", "Bearer $authToken")
                }

                val call = client.newCall(reqBuilder.build())
                activeCall = call
                try {
                  call.execute().use { resp ->
                    if (resp.code == 404 && isStreamEndpoint) {
                      return@use
                    }
                    if (!resp.isSuccessful) {
                      val code = resp.code
                      transient = code == 429 || code == 502 || code == 503 || code == 504
                      val serverMsg =
                        try {
                          JSONObject(resp.body?.string().orEmpty()).optString("error", resp.message)
                        } catch (_: Throwable) {
                          resp.message
                        }
                      lastError = "HTTP $code: $serverMsg"
                      if (!transient || !isStreamEndpoint) {
                        return@withContext SynthesisOutcome.Failed(
                          providerId = kind.providerId,
                          reasonCode = "HTTP_$code",
                          preservedVoiceId = request.profile.voiceId,
                          errorMessage =
                            "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। ($lastError — অন্য কোনো Default ভয়েস ব্যবহার করা হয়নি।)",
                          isTransient = transient,
                        )
                      }
                    } else {
                      val bytes = resp.body?.bytes()
                      val contentType = resp.header("Content-Type").orEmpty().lowercase()
                      if (interrupted) {
                        return@withContext SynthesisOutcome.Failed(
                          providerId = kind.providerId,
                          reasonCode = "INTERRUPTED",
                          preservedVoiceId = request.profile.voiceId,
                          errorMessage = "ভয়েস আউটপুট থামানো হয়েছে।",
                          isTransient = true,
                        )
                      }
                      if (bytes == null || bytes.size < 256) {
                        lastError = "খালি অডিও ডেটা"
                        return@withContext SynthesisOutcome.Failed(
                          providerId = kind.providerId,
                          reasonCode = "EMPTY_AUDIO",
                          preservedVoiceId = request.profile.voiceId,
                          errorMessage =
                            "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। (প্রক্সি থেকে খালি অডিও এসেছে।)",
                          isTransient = true,
                        )
                      }
                      if (!startedSpeaking) {
                        startedSpeaking = true
                        onSpeakingChanged(true)
                        onAmplitudeChanged(0.55f)
                      }
                      usedStreamEndpoint = usedStreamEndpoint || isStreamEndpoint
                      val ext = if ("wav" in contentType) "wav" else "mp3"
                      chunkPlayed = playAudioBytesAndAwait(bytes, request.volume, ext)
                    }
                  }
                } catch (e: Exception) {
                  if (interrupted || call.isCanceled()) {
                    return@withContext SynthesisOutcome.Failed(
                      providerId = kind.providerId,
                      reasonCode = "INTERRUPTED",
                      preservedVoiceId = request.profile.voiceId,
                      errorMessage = "ভয়েস আউটপুট থামানো হয়েছে।",
                      isTransient = true,
                    )
                  }
                  Log.w(TAG, "Authorized voice proxy request failed ($endpoint)", e)
                  lastError = e.localizedMessage ?: e.javaClass.simpleName
                  transient = true
                  if (isStreamEndpoint) delay(350L)
                } finally {
                  if (activeCall === call) activeCall = null
                }
                if (chunkPlayed || interrupted) break
              }

              if (!chunkPlayed) {
                if (interrupted) {
                  return@withContext SynthesisOutcome.Failed(
                    providerId = kind.providerId,
                    reasonCode = "INTERRUPTED",
                    preservedVoiceId = request.profile.voiceId,
                    errorMessage = "ভয়েস আউটপুট থামানো হয়েছে।",
                    isTransient = true,
                  )
                }
                return@withContext SynthesisOutcome.Failed(
                  providerId = kind.providerId,
                  reasonCode = "NETWORK_ERROR",
                  preservedVoiceId = request.profile.voiceId,
                  errorMessage =
                    "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। ($lastError — অন্য কোনো Default ভয়েস ব্যবহার করা হয়নি।)",
                  isTransient = transient,
                )
              }
            }

            SynthesisOutcome.Started(
              providerId = kind.providerId,
              usedVoiceId = request.profile.voiceId,
              streamed = usedStreamEndpoint,
              detail =
                "${request.profile.displayName} • ${kind.label} • $effectiveLangTag • ${chunks.size} part(s)",
            )
          } finally {
            stopPlayback(notifySpeakingChanged = startedSpeaking)
          }
        }

      override fun stop() {
        interrupted = true
        try {
          activeCall?.cancel()
        } catch (_: Throwable) {
        }
        activeCall = null
        stopPlayback()
      }
    }

  suspend fun enrollVoiceSample(
    gender: VoiceGender,
    profileName: String,
    sampleFile: File,
    consentConfirmed: Boolean,
    authorizationNote: String,
  ): VoiceEnrollmentOutcome =
    withContext(Dispatchers.IO) {
      val baseUrl = proxyBaseUrlProvider().trim().trimEnd('/')
      if (!isValidHttpsProxyUrl(baseUrl)) {
        return@withContext VoiceEnrollmentOutcome.Failed(
          reasonCode = "PROXY_UNCONFIGURED",
          errorMessage = "এনরোলমেন্টের জন্য আগে বৈধ HTTPS ভয়েস প্রক্সি URL সেট করুন।",
        )
      }
      if (!sampleFile.exists() || sampleFile.length() < 40_000L) {
        return@withContext VoiceEnrollmentOutcome.Failed(
          reasonCode = "SAMPLE_INVALID",
          errorMessage = "ভয়েস এনরোলমেন্টের জন্য পর্যাপ্ত পরিষ্কার অডিও ফাইল পাওয়া যায়নি।",
        )
      }
      if (!consentConfirmed || authorizationNote.trim().length < 10) {
        return@withContext VoiceEnrollmentOutcome.Failed(
          reasonCode = "CONSENT_REQUIRED",
          errorMessage = "স্পিকারের স্পষ্ট সম্মতি নিশ্চিত করুন এবং কমপক্ষে ১০ অক্ষরের নোট লিখুন।",
        )
      }
      if (sampleFile.length() > 8L * 1024L * 1024L) {
        return@withContext VoiceEnrollmentOutcome.Failed(
          reasonCode = "SAMPLE_TOO_LARGE",
          errorMessage = "প্রক্সি আপলোডের জন্য অডিওটি ৮ MB-এর নিচে হতে হবে (প্রস্তুতকৃত 24 kHz mono WAV ব্যবহার করুন)।",
        )
      }
      try {
        val bytes = sampleFile.readBytes()
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val mime = if (sampleFile.extension.lowercase() == "wav") "audio/wav" else "audio/mpeg"
        val payload =
          JSONObject().apply {
            put("name", profileName.ifBlank { "JARVIS ${gender.label} Voice" })
            put("gender", gender.name)
            put("consentConfirmed", true)
            put("speakerAuthorizationNote", authorizationNote.trim())
            put("mimeType", mime)
            put("audioBase64", b64)
          }
        val reqBuilder =
          Request.Builder()
            .url("$baseUrl/enroll")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        val authToken = clientAuthTokenProvider().trim()
        if (authToken.isNotEmpty()) {
          reqBuilder.header("Authorization", "Bearer $authToken")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
          val bodyStr = resp.body?.string().orEmpty()
          val json = try { JSONObject(bodyStr) } catch (_: Throwable) { JSONObject() }
          if (!resp.isSuccessful) {
            return@withContext VoiceEnrollmentOutcome.Failed(
              reasonCode = "HTTP_${resp.code}",
              errorMessage = json.optString("error", "এনরোলমেন্ট ব্যর্থ (HTTP ${resp.code})।"),
            )
          }
          val voiceId = json.optString("voiceId", "").trim()
          if (!isValidAuthorizedVoiceId(voiceId)) {
            return@withContext VoiceEnrollmentOutcome.Failed(
              reasonCode = "INVALID_ID_RETURNED",
              errorMessage = "সার্ভার থেকে বৈধ Voice ID পাওয়া যায়নি।",
            )
          }
          VoiceEnrollmentOutcome.Enrolled(
            voiceId = voiceId,
            message = json.optString("nextStep", "Voice ID পাওয়া গেছে এবং প্রোফাইলে লক করা হয়েছে।"),
          )
        }
      } catch (e: Exception) {
        VoiceEnrollmentOutcome.Failed(
          reasonCode = "NETWORK_ERROR",
          errorMessage = "এনরোলমেন্ট অনুরোধ ব্যর্থ: ${e.localizedMessage ?: e.javaClass.simpleName}",
        )
      }
    }

  override suspend fun healthCheck(): Pair<Boolean, String> =
    withContext(Dispatchers.IO) {
      val baseUrl = proxyBaseUrlProvider().trim().trimEnd('/')
      if (baseUrl.isBlank()) {
        return@withContext false to "HTTPS ভয়েস প্রক্সি URL সেট করা নেই (voice-proxy/ ডিপ্লয় করুন)"
      }
      if (!isValidHttpsProxyUrl(baseUrl)) {
        return@withContext false to "নিরাপত্তার জন্য Proxy URL অবশ্যই বৈধ https:// হতে হবে"
      }
      return@withContext try {
        val reqBuilder = Request.Builder().url("$baseUrl/health").get()
        val authToken = clientAuthTokenProvider().trim()
        if (authToken.isNotEmpty()) {
          reqBuilder.header("Authorization", "Bearer $authToken")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
          if (resp.isSuccessful) {
            val bodyStr = resp.body?.string().orEmpty()
            val detail =
              try {
                val json = JSONObject(bodyStr)
                val backendMode = json.optString("backendMode", "elevenlabs")
                val maleOk = json.optBoolean("maleVoiceConfigured", false)
                val femaleOk = json.optBoolean("femaleVoiceConfigured", false)
                val keyOk = json.optBoolean("providerKeyConfigured", false)
                val localOk = json.optBoolean("localTtsConfigured", false)
                val streamOk = json.optBoolean("streamingSupported", false)
                val backendStatus =
                  if (backendMode == "local_open_source") "LocalTTS=${if (localOk) "OK" else "MISSING"}"
                  else "Key=${if (keyOk) "OK" else "MISSING"}"
                "HTTP ${resp.code} • Mode=$backendMode • $backendStatus • Male=${if (maleOk) "LOCKED" else "PENDING"} • Female=${if (femaleOk) "LOCKED" else "PENDING"} • Stream=${if (streamOk) "ON" else "OFF"}"
              } catch (_: Throwable) {
                "Voice Proxy সংযুক্ত (HTTP ${resp.code})"
              }
            true to detail
          } else {
            false to "Voice Proxy ত্রুটি (HTTP ${resp.code})"
          }
        }
      } catch (e: Exception) {
        false to "Voice Proxy পৌঁছানো যায়নি: ${e.localizedMessage ?: "Network error"}"
      }
    }

  private suspend fun playAudioBytesAndAwait(
    bytes: ByteArray,
    volume: Float,
    extension: String,
  ): Boolean {
    if (interrupted) return false
    val tmp = File(context.cacheDir, "jarvis_authorized_voice_${UUID.randomUUID()}.$extension")
    tmp.writeBytes(bytes)
    return suspendCancellableCoroutine { cont ->
      val resumed = AtomicBoolean(false)
      fun finish(ok: Boolean) {
        if (resumed.compareAndSet(false, true)) {
          stopPlayback(notifySpeakingChanged = false)
          deleteTempFileQuietly(tmp)
          if (cont.isActive) cont.resume(ok)
        }
      }
      var mp: MediaPlayer? = null
      try {
        val created =
          MediaPlayer().apply {
            setAudioAttributes(
              AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .build()
            )
            setDataSource(tmp.absolutePath)
            val clamped = volume.coerceIn(0.05f, 1.0f)
            setVolume(clamped, clamped)
            setOnCompletionListener { finish(ok = true) }
            setOnErrorListener { _, _, _ ->
              finish(ok = false)
              true
            }
            prepare()
          }
        mp = created
        synchronized(playerLock) {
          if (interrupted) {
            try {
              created.release()
            } catch (_: Throwable) {
            }
            deleteTempFileQuietly(tmp)
            if (resumed.compareAndSet(false, true) && cont.isActive) cont.resume(false)
            return@suspendCancellableCoroutine
          }
          activePlayer = created
          activeTempFile = tmp
          created.start()
        }
        cont.invokeOnCancellation {
          finish(ok = false)
        }
      } catch (_: Throwable) {
        try {
          mp?.release()
        } catch (_: Throwable) {
        }
        deleteTempFileQuietly(tmp)
        if (resumed.compareAndSet(false, true) && cont.isActive) cont.resume(false)
      }
    }
  }

  private fun stopPlayback(notifySpeakingChanged: Boolean = true) {
    val player: MediaPlayer?
    val tempFile: File?
    synchronized(playerLock) {
      player = activePlayer
      tempFile = activeTempFile
      activePlayer = null
      activeTempFile = null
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
    if (notifySpeakingChanged) {
      onAmplitudeChanged(0f)
      onSpeakingChanged(false)
    }
  }

  private fun deleteTempFileQuietly(file: File?) {
    if (file == null) return
    try {
      if (file.exists()) file.delete()
    } catch (_: Throwable) {
    }
  }

  companion object {
    /**
     * Strict HTTPS proxy URL validator used by both synthesis, enrollment, and diagnostics.
     * Rejects non-HTTPS schemes, blank hosts, malformed URLs, and embedded userInfo credentials.
     */
    fun isValidHttpsProxyUrl(raw: String): Boolean {
      val trimmed = raw.trim()
      if (trimmed.isBlank()) return false
      return try {
        val url = URL(trimmed)
        url.protocol.equals("https", ignoreCase = true) &&
          !url.host.isNullOrBlank() &&
          url.userInfo.isNullOrEmpty() &&
          !trimmed.any { it.isWhitespace() }
      } catch (_: Throwable) {
        false
      }
    }
  }
}
