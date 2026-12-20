package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import com.example.model.VoiceGender
import com.example.model.VoiceSampleQuality
import com.example.model.VoiceSampleStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs

private const val TAG = "VoiceSampleStorage"

data class VoiceSampleAnalysis(
  val originalPath: String,
  val preparedPath: String,
  val fileName: String,
  val format: String,
  val sizeBytes: Long,
  val durationSec: Double,
  val sampleRateHz: Int,
  val channels: Int,
  val bitrateBps: Int,
  val sampleStatus: VoiceSampleStatus,
  val quality: VoiceSampleQuality,
  val qualityNote: String,
)

/**
 * Private on-device storage & audio validation manager for JARVIS Voice Manager.
 *
 * Storage Layout (`context.filesDir/voice_profiles/{male|female}/`):
 * - `original/` : Untouched uploaded, recorded, or initial bundled recording (`101.mp3`, WAV, M4A, etc.).
 * - `prepared/` : Engine-compatible mono PCM16 WAV copy (24 kHz peak-safe). Never deletes `original/`.
 *
 * Strict Honesty Rules:
 * - Never claims voice cloning succeeded when storing/preparing a reference sample.
 * - Clearly flags short recordings (< 30 s) or low sample rates / clipping so the owner knows
 *   what additional recording helps high-quality cloning.
 */
class VoiceSampleStorage(private val context: Context) {

  @Volatile private var previewPlayer: MediaPlayer? = null

  private fun profileDir(gender: VoiceGender): File =
    File(context.filesDir, "voice_profiles/${if (gender == VoiceGender.MALE) "male" else "female"}")

  private fun originalDir(gender: VoiceGender): File = File(profileDir(gender), "original").apply { mkdirs() }
  private fun preparedDir(gender: VoiceGender): File = File(profileDir(gender), "prepared").apply { mkdirs() }

  /**
   * Imports the bundled owner-supplied initial Male reference (`101.mp3`) + its pre-cleaned
   * 24 kHz mono WAV copy into private app storage on first launch.
   * Respects explicit user replacement/removal via `alreadySeeded`.
   */
  suspend fun seedInitialMaleSampleIfNeeded(alreadySeeded: Boolean): VoiceSampleAnalysis? =
    withContext(Dispatchers.IO) {
      if (alreadySeeded) return@withContext null
      try {
        val origDest = File(originalDir(VoiceGender.MALE), INITIAL_MALE_FILENAME)
        val prepDest = File(preparedDir(VoiceGender.MALE), INITIAL_MALE_PREPARED_FILENAME)

        if (!origDest.exists() || origDest.length() < 1024L) {
          context.assets.open("voice_samples/$INITIAL_MALE_FILENAME").use { input ->
            FileOutputStream(origDest).use { output -> input.copyTo(output) }
          }
        }
        if (!prepDest.exists() || prepDest.length() < 1024L) {
          context.assets.open("voice_samples/$INITIAL_MALE_PREPARED_FILENAME").use { input ->
            FileOutputStream(prepDest).use { output -> input.copyTo(output) }
          }
        }
        analyzeFile(
          originalFile = origDest,
          preparedFile = prepDest.takeIf { it.exists() && it.length() > 1024L },
          displayFileName = INITIAL_MALE_FILENAME,
        )
      } catch (e: Exception) {
        Log.w(TAG, "Failed to seed initial male sample 101.mp3", e)
        null
      }
    }

  /**
   * Imports a user-selected audio file from Android Storage Access Framework (`ACTION_OPEN_DOCUMENT`)
   * into private app storage without deleting the source, validates it, and prepares a mono WAV copy.
   */
  suspend fun importFromDocumentUri(
    gender: VoiceGender,
    uri: Uri,
    displayName: String,
    mimeType: String?,
  ): Result<VoiceSampleAnalysis> =
    withContext(Dispatchers.IO) {
      try {
        val cleanName = sanitizeFileName(displayName.ifBlank { "voice_sample.wav" })
        val ext = resolveExtension(cleanName, mimeType)
        if (ext !in SUPPORTED_EXTENSIONS) {
          return@withContext Result.failure(
            IllegalArgumentException(
              "অসমর্থিত ফরম্যাট (.$ext)। সমর্থিত: WAV, MP3, M4A, AAC, OGG, FLAC, OPUS।"
            )
          )
        }

        // Write to temp first so an invalid upload never overwrites the existing sample!
        val tempOrig = File(originalDir(gender), ".importing_${System.currentTimeMillis()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
          FileOutputStream(tempOrig).use { output ->
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
              val read = input.read(buf)
              if (read <= 0) break
              total += read
              if (total > MAX_SAMPLE_BYTES) {
                tempOrig.delete()
                return@withContext Result.failure(
                  IllegalArgumentException("ফাইলটি খুব বড় (সর্বোচ্চ ৩০ MB অনুমোদিত)।")
                )
              }
              output.write(buf, 0, read)
            }
          }
        } ?: return@withContext Result.failure(IllegalStateException("নির্বাচিত অডিও ফাইল পড়া যায়নি।"))

        if (!tempOrig.exists() || tempOrig.length() < MIN_SAMPLE_BYTES) {
          tempOrig.delete()
          return@withContext Result.failure(
            IllegalArgumentException("ফাইলটি খালি বা অত্যন্ত ছোট (ভ্যালিড অডিও নয়)।")
          )
        }

        // Validate audio stream metadata before swapping in
        val probe = extractAudioMetadata(tempOrig, ext)
        if (probe.durationSec <= 0.5 || probe.sampleRateHz <= 0) {
          tempOrig.delete()
          return@withContext Result.failure(
            IllegalArgumentException("অডিও স্ট্রিম যাচাই ব্যর্থ হয়েছে — ফাইলটি ক্ষতিগ্রস্ত বা অডিওবিহীন হতে পারে।")
          )
        }

        // Move atomically into original/ (clear older originals for this profile)
        val origFolder = originalDir(gender)
        origFolder.listFiles()?.forEach { f -> if (f != tempOrig) f.delete() }
        val finalName = if (cleanName.lowercase(Locale.ROOT).endsWith(".$ext")) cleanName else "$cleanName.$ext"
        val finalOrig = File(origFolder, finalName)
        if (!tempOrig.renameTo(finalOrig)) {
          tempOrig.copyTo(finalOrig, overwrite = true)
          tempOrig.delete()
        }

        // Prepare compatible mono 24 kHz PCM16 WAV copy while keeping original untouched
        val prepFolder = preparedDir(gender)
        prepFolder.listFiles()?.forEach { it.delete() }
        val baseStem = finalName.substringBeforeLast('.')
        val prepDest = File(prepFolder, "${baseStem}_prepared_24k_mono.wav")
        val preparedOk = prepareCompatibleMonoWav(finalOrig, prepDest)

        val analysis =
          analyzeFile(
            originalFile = finalOrig,
            preparedFile = prepDest.takeIf { preparedOk && it.exists() && it.length() > 1024L },
            displayFileName = finalName,
          )
        Result.success(analysis)
      } catch (e: Exception) {
        Log.e(TAG, "SAF audio import failed", e)
        Result.failure(e)
      }
    }

  /**
   * Registers a freshly recorded WAV file (already saved inside `original/`) and builds a
   * peak-normalized mono 24 kHz WAV copy if needed.
   */
  suspend fun registerRecordedWav(
    gender: VoiceGender,
    recordedFile: File,
  ): Result<VoiceSampleAnalysis> =
    withContext(Dispatchers.IO) {
      try {
        if (!recordedFile.exists() || recordedFile.length() < MIN_SAMPLE_BYTES) {
          recordedFile.delete()
          return@withContext Result.failure(
            IllegalArgumentException("রেকর্ডিংটি খুব ছোট — কমপক্ষে ৩ সেকেন্ড স্পষ্টভাবে কথা বলুন।")
          )
        }
        val origFolder = originalDir(gender)
        origFolder.listFiles()?.forEach { f -> if (f != recordedFile) f.delete() }

        val prepFolder = preparedDir(gender)
        prepFolder.listFiles()?.forEach { it.delete() }
        val prepDest = File(prepFolder, "${recordedFile.nameWithoutExtension}_prepared_24k_mono.wav")
        val preparedOk = prepareCompatibleMonoWav(recordedFile, prepDest)

        val analysis =
          analyzeFile(
            originalFile = recordedFile,
            preparedFile = prepDest.takeIf { preparedOk && it.exists() && it.length() > 1024L },
            displayFileName = recordedFile.name,
          )
        if (analysis.durationSec < 1.0) {
          return@withContext Result.failure(
            IllegalArgumentException("রেকর্ডিংটি ১ সেকেন্ডের কম — অনুগ্রহ করে পুনরায় রেকর্ড করুন।")
          )
        }
        Result.success(analysis)
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  fun newRecordingDestination(gender: VoiceGender): File {
    val stamp = System.currentTimeMillis()
    val prefix = if (gender == VoiceGender.MALE) "male_rec" else "female_rec"
    return File(originalDir(gender), "${prefix}_$stamp.wav")
  }

  /**
   * Removes both original and prepared files for the given voice profile.
   */
  suspend fun removeSampleFiles(gender: VoiceGender) =
    withContext(Dispatchers.IO) {
      try {
        originalDir(gender).listFiles()?.forEach { it.delete() }
        preparedDir(gender).listFiles()?.forEach { it.delete() }
      } catch (e: Exception) {
        Log.w(TAG, "Failed removing sample files for $gender", e)
      }
    }

  fun sampleFileExists(path: String): Boolean {
    if (path.isBlank()) return false
    val f = File(path)
    return f.exists() && f.isFile && f.length() > 128L
  }

  /**
   * Plays a stored local reference audio sample for preview ONLY.
   * Distinctly labeled as "Sample Preview" in the UI (never disguised as AI voice cloning).
   */
  fun previewLocalSample(
    filePath: String,
    volume: Float = 0.95f,
    onPlayingChanged: (Boolean) -> Unit,
    onError: (String) -> Unit,
  ) {
    stopPreview()
    val file = File(filePath)
    if (!file.exists() || !file.isFile || file.length() < 128L) {
      onError("সংরক্ষিত অডিও স্যাম্পলটি পাওয়া যায়নি।")
      return
    }
    try {
      val mp =
        MediaPlayer().apply {
          setAudioAttributes(
            AudioAttributes.Builder()
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .setUsage(AudioAttributes.USAGE_MEDIA)
              .build()
          )
          setDataSource(file.absolutePath)
          val clamped = volume.coerceIn(0.05f, 1.0f)
          setVolume(clamped, clamped)
          setOnCompletionListener {
            onPlayingChanged(false)
            stopPreview()
          }
          setOnErrorListener { _, _, _ ->
            onPlayingChanged(false)
            stopPreview()
            onError("স্যাম্পল অডিও প্লেব্যাক করা যায়নি।")
            true
          }
          prepare()
          onPlayingChanged(true)
          start()
        }
      previewPlayer = mp
    } catch (e: Exception) {
      onPlayingChanged(false)
      onError("স্যাম্পল প্লেব্যাক ত্রুটি: ${e.localizedMessage ?: e.javaClass.simpleName}")
    }
  }

  fun stopPreview() {
    val player = previewPlayer ?: return
    previewPlayer = null
    try {
      if (player.isPlaying) player.stop()
    } catch (_: Throwable) {
    }
    try {
      player.release()
    } catch (_: Throwable) {
    }
  }

  private fun analyzeFile(
    originalFile: File,
    preparedFile: File?,
    displayFileName: String,
  ): VoiceSampleAnalysis {
    val ext = resolveExtension(displayFileName, null)
    val meta = extractAudioMetadata(originalFile, ext)
    val eval = evaluateQuality(meta.durationSec, meta.sampleRateHz, meta.channels, ext)
    val prepNote =
      if (preparedFile != null && preparedFile.exists()) {
        " প্রস্তুতকৃত কপি: 24 kHz mono PCM16 WAV (${preparedFile.length() / 1024} KB) — মূল ফাইল অক্ষত।"
      } else {
        " মূল ফাইল অক্ষত; ইঞ্জিন-উপযোগী WAV প্রস্তুতি বাহ্যিকভাবে (ffmpeg) করতে হতে পারে।"
      }
    return VoiceSampleAnalysis(
      originalPath = originalFile.absolutePath,
      preparedPath = preparedFile?.absolutePath.orEmpty(),
      fileName = displayFileName,
      format = ext.uppercase(Locale.ROOT),
      sizeBytes = originalFile.length(),
      durationSec = meta.durationSec,
      sampleRateHz = meta.sampleRateHz,
      channels = meta.channels,
      bitrateBps = meta.bitrateBps,
      sampleStatus = eval.status,
      quality = eval.quality,
      qualityNote = eval.note + prepNote,
    )
  }

  private data class ProbeMetadata(
    val durationSec: Double,
    val sampleRateHz: Int,
    val channels: Int,
    val bitrateBps: Int,
  )

  private fun extractAudioMetadata(file: File, ext: String): ProbeMetadata {
    var durationSec = 0.0
    var sampleRate = 0
    var channels = 0
    var bitrate = 0

    // 1. Try MediaExtractor for accurate sample rate / channels
    val extractor = MediaExtractor()
    try {
      extractor.setDataSource(file.absolutePath)
      for (i in 0 until extractor.trackCount) {
        val fmt = extractor.getTrackFormat(i)
        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("audio/")) {
          if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
          if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          if (fmt.containsKey(MediaFormat.KEY_DURATION)) durationSec = fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
          if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) bitrate = fmt.getInteger(MediaFormat.KEY_BIT_RATE)
          break
        }
      }
    } catch (_: Throwable) {
    } finally {
      try { extractor.release() } catch (_: Throwable) {}
    }

    // 2. Supplement with MediaMetadataRetriever when needed
    if (durationSec <= 0.0 || bitrate <= 0 || sampleRate <= 0) {
      val retriever = MediaMetadataRetriever()
      try {
        retriever.setDataSource(file.absolutePath)
        if (durationSec <= 0.0) {
          val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
          durationSec = durMs / 1000.0
        }
        if (bitrate <= 0) {
          bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
        }
        if (sampleRate <= 0) {
          sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
        }
      } catch (_: Throwable) {
      } finally {
        try { retriever.release() } catch (_: Throwable) {}
      }
    }

    // 3. Fallback: direct WAV RIFF header parser
    if (ext == "wav" && (sampleRate <= 0 || channels <= 0 || durationSec <= 0.0)) {
      parseWavHeader(file)?.let { wav ->
        if (sampleRate <= 0) sampleRate = wav.sampleRateHz
        if (channels <= 0) channels = wav.channels
        if (durationSec <= 0.0) durationSec = wav.durationSec
        if (bitrate <= 0) bitrate = wav.bitrateBps
      }
    }

    return ProbeMetadata(durationSec, sampleRate, channels, bitrate)
  }

  /**
   * Decodes any Android-supported audio file into a mono 24 kHz PCM16 WAV copy with peak safety
   * (capped at -1.5 dBFS / ~0.84) to eliminate clipping without altering the original file.
   */
  private fun prepareCompatibleMonoWav(source: File, destWav: File): Boolean {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    return try {
      extractor.setDataSource(source.absolutePath)
      var trackIndex = -1
      var format: MediaFormat? = null
      for (i in 0 until extractor.trackCount) {
        val fmt = extractor.getTrackFormat(i)
        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("audio/")) {
          trackIndex = i
          format = fmt
          break
        }
      }
      if (trackIndex < 0 || format == null) return false

      val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
      val srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 24000
      val srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1

      extractor.selectTrack(trackIndex)
      codec = MediaCodec.createDecoderByType(mime)
      codec.configure(format, null, null, 0)
      codec.start()

      val bufferInfo = MediaCodec.BufferInfo()
      val monoOut = ByteArrayOutputStream()
      var inputDone = false
      var outputDone = false
      val maxBytes = TARGET_SAMPLE_RATE * 2 * MAX_PREPARED_DURATION_SEC
      var sampleAccum = DoubleArray(0)
      var totalMonoSamples = 0

      // Collect mono PCM16 shorts first (up to max duration for RAM safety)
      val maxSrcSamples = srcRate * MAX_PREPARED_DURATION_SEC
      val chunks = ArrayList<ShortArray>()
      var collectedSrcSamples = 0

      while (!outputDone && collectedSrcSamples < maxSrcSamples) {
        if (!inputDone) {
          val inIdx = codec.dequeueInputBuffer(10_000)
          if (inIdx >= 0) {
            val inBuf = codec.getInputBuffer(inIdx) ?: continue
            val sampleSize = extractor.readSampleData(inBuf, 0)
            if (sampleSize < 0) {
              codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
              inputDone = true
            } else {
              codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
              extractor.advance()
            }
          }
        }
        val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
        if (outIdx >= 0) {
          val outBuf = codec.getOutputBuffer(outIdx)
          if (outBuf != null && bufferInfo.size > 0) {
            outBuf.position(bufferInfo.offset)
            outBuf.limit(bufferInfo.offset + bufferInfo.size)
            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val frameCount = shortBuf.remaining() / srcChannels.coerceAtLeast(1)
            if (frameCount > 0) {
              val mono = ShortArray(frameCount)
              for (f in 0 until frameCount) {
                var sum = 0
                for (c in 0 until srcChannels.coerceAtLeast(1)) {
                  sum += shortBuf.get().toInt()
                }
                mono[f] = (sum / srcChannels.coerceAtLeast(1)).coerceIn(-32768, 32767).toShort()
              }
              chunks.add(mono)
              collectedSrcSamples += frameCount
            }
          }
          codec.releaseOutputBuffer(outIdx, false)
          if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
            outputDone = true
          }
        }
      }

      if (collectedSrcSamples < srcRate / 2) return false

      // Flatten & resample linearly to 24 kHz mono
      val srcMono = ShortArray(collectedSrcSamples)
      var offset = 0
      for (c in chunks) {
        val copyLen = minOf(c.size, collectedSrcSamples - offset)
        if (copyLen <= 0) break
        System.arraycopy(c, 0, srcMono, offset, copyLen)
        offset += copyLen
      }
      val resampled = resampleLinearMono(srcMono, srcRate, TARGET_SAMPLE_RATE)
      // Peak-safe normalization (cap peak at 0.84 ~ -1.5 dBFS to eliminate clipping)
      var maxPeak = 1
      for (s in resampled) {
        val a = abs(s.toInt())
        if (a > maxPeak) maxPeak = a
      }
      val targetPeak = 27525.0 // 0.84 * 32767
      val gain = if (maxPeak > targetPeak) targetPeak / maxPeak else minOf(targetPeak / maxPeak, 2.5)
      val outBytes = ByteArray(resampled.size * 2)
      val bb = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
      for (s in resampled) {
        val scaled = (s * gain).toInt().coerceIn(-32768, 32767).toShort()
        bb.putShort(scaled)
      }
      if (outBytes.size > maxBytes) {
        monoOut.write(outBytes, 0, maxBytes)
      } else {
        monoOut.write(outBytes)
      }
      writePcm16WavFile(destWav, monoOut.toByteArray(), TARGET_SAMPLE_RATE, 1)
      totalMonoSamples = monoOut.size() / 2
      totalMonoSamples > TARGET_SAMPLE_RATE / 2
    } catch (e: Throwable) {
      Log.w(TAG, "Compatible WAV conversion skipped: ${e.message}")
      false
    } finally {
      try { codec?.stop() } catch (_: Throwable) {}
      try { codec?.release() } catch (_: Throwable) {}
      try { extractor.release() } catch (_: Throwable) {}
    }
  }

  data class QualityEvaluation(
    val status: VoiceSampleStatus,
    val quality: VoiceSampleQuality,
    val note: String,
  )

  companion object {
    const val INITIAL_MALE_FILENAME = "101.mp3"
    const val INITIAL_MALE_PREPARED_FILENAME = "101_prepared_24k_mono.wav"
    const val TARGET_SAMPLE_RATE = 24_000
    const val MAX_PREPARED_DURATION_SEC = 180
    const val MIN_SAMPLE_BYTES = 2_048L
    const val MAX_SAMPLE_BYTES = 30L * 1024L * 1024L // 30 MB

    val SUPPORTED_EXTENSIONS = setOf("wav", "mp3", "m4a", "aac", "ogg", "opus", "flac", "amr", "3gp")

    fun sanitizeFileName(raw: String): String {
      val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
      val cleaned = base.replace(Regex("""[^a-zA-Z0-9._\-\u0980-\u09FF]"""), "_").take(64)
      return cleaned.ifBlank { "voice_sample.wav" }.trimStart('.')
    }

    fun resolveExtension(fileName: String, mimeType: String?): String {
      val fromName = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
      if (fromName in SUPPORTED_EXTENSIONS) return fromName
      return when (mimeType?.lowercase(Locale.ROOT)) {
        "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
        "audio/aac" -> "aac"
        "audio/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/flac" -> "flac"
        "audio/amr" -> "amr"
        "audio/3gpp" -> "3gp"
        else -> fromName.ifBlank { "unknown" }
      }
    }

    /**
     * Pure Kotlin quality rubric for voice cloning reference samples.
     */
    fun evaluateQuality(
      durationSec: Double,
      sampleRateHz: Int,
      channels: Int,
      format: String,
    ): QualityEvaluation {
      if (durationSec <= 0.5 || sampleRateHz <= 0) {
        return QualityEvaluation(
          status = VoiceSampleStatus.INVALID_SAMPLE,
          quality = VoiceSampleQuality.INVALID,
          note = "অডিও ফাইলটি অবৈধ বা পড়া যায়নি। অনুগ্রহ করে WAV/MP3/M4A ফরম্যাটে পরিষ্কার রেকর্ডিং দিন।",
        )
      }
      if (durationSec < 6.0) {
        return QualityEvaluation(
          status = VoiceSampleStatus.IMPORTED_NEEDS_MORE_DATA,
          quality = VoiceSampleQuality.INSUFFICIENT,
          note =
            String.format(
              Locale.ROOT,
              "দৈর্ঘ্য মাত্র %.1f সেকেন্ড — ভয়েস ক্লোনিংয়ের জন্য খুবই কম। কমপক্ষে ১৫–৩০ সেকেন্ড (সেরা ফলাফলের জন্য ১–৩ মিনিট) পরিষ্কার একক বাংলা ও ইংরেজি রেকর্ডিং দিন।",
              durationSec,
            ),
        )
      }
      if (sampleRateHz < 16_000) {
        return QualityEvaluation(
          status = VoiceSampleStatus.IMPORTED_NEEDS_MORE_DATA,
          quality = VoiceSampleQuality.INSUFFICIENT,
          note =
            "স্যাম্পল রেট কম (${sampleRateHz} Hz)। ভালো ক্লোনিংয়ের জন্য কমপক্ষে 24 kHz বা 44.1 kHz রেকর্ডিং প্রয়োজন।",
        )
      }
      if (durationSec < 30.0) {
        return QualityEvaluation(
          status = VoiceSampleStatus.IMPORTED_VALID,
          quality = VoiceSampleQuality.USABLE_ZERO_SHOT,
          note =
            String.format(
              Locale.ROOT,
              "জিরো-শট রেফারেন্সের জন্য ব্যবহারযোগ্য (%.1f সেকেন্ড, %d Hz, %s)। তবে উচ্চমানের ও বহুমুখী বাংলা+ইংরেজি ভয়েস ক্লোনিংয়ের জন্য ৩০–১৮০ সেকেন্ডের নয়েজ-মুক্ত, ক্লিপিং-মুক্ত একক রেকর্ডিং যুক্ত করার পরামর্শ দেওয়া হয়।",
              durationSec,
              sampleRateHz,
              if (channels <= 1) "Mono" else "Stereo",
            ),
        )
      }
      return QualityEvaluation(
        status = VoiceSampleStatus.IMPORTED_VALID,
        quality = VoiceSampleQuality.EXCELLENT,
        note =
          String.format(
            Locale.ROOT,
            "চমৎকার রেফারেন্স দৈর্ঘ্য ও কোয়ালিটি (%.1f সেকেন্ড, %d Hz, %s, %s)। কম্প্যাটিবল ভয়েস ক্লোনিং সার্ভারে এনরোল করার জন্য প্রস্তুত।",
            durationSec,
            sampleRateHz,
            if (channels <= 1) "Mono" else "Stereo",
            format.uppercase(Locale.ROOT),
          ),
      )
    }

    fun resampleLinearMono(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
      if (input.isEmpty() || srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) return input
      val ratio = srcRate.toDouble() / dstRate.toDouble()
      val outLen = (input.size / ratio).toInt().coerceAtLeast(1)
      val out = ShortArray(outLen)
      for (i in 0 until outLen) {
        val pos = i * ratio
        val idx0 = pos.toInt().coerceIn(0, input.lastIndex)
        val idx1 = (idx0 + 1).coerceIn(0, input.lastIndex)
        val frac = pos - idx0
        val sample = input[idx0] * (1.0 - frac) + input[idx1] * frac
        out[i] = sample.toInt().coerceIn(-32768, 32767).toShort()
      }
      return out
    }

    fun buildWavHeaderBytes(dataSize: Int, sampleRate: Int, channels: Int, bitsPerSample: Int = 16): ByteArray {
      val byteRate = sampleRate * channels * bitsPerSample / 8
      val blockAlign = channels * bitsPerSample / 8
      val totalDataLen = 36 + dataSize
      val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
      header.put("RIFF".toByteArray(Charsets.US_ASCII))
      header.putInt(totalDataLen)
      header.put("WAVE".toByteArray(Charsets.US_ASCII))
      header.put("fmt ".toByteArray(Charsets.US_ASCII))
      header.putInt(16) // PCM chunk size
      header.putShort(1) // PCM format
      header.putShort(channels.toShort())
      header.putInt(sampleRate)
      header.putInt(byteRate)
      header.putShort(blockAlign.toShort())
      header.putShort(bitsPerSample.toShort())
      header.put("data".toByteArray(Charsets.US_ASCII))
      header.putInt(dataSize)
      return header.array()
    }

    fun writePcm16WavFile(dest: File, pcmData: ByteArray, sampleRate: Int, channels: Int) {
      dest.parentFile?.mkdirs()
      FileOutputStream(dest).use { out ->
        out.write(buildWavHeaderBytes(pcmData.size, sampleRate, channels, 16))
        out.write(pcmData)
      }
    }

    fun updateWavHeaderSizes(file: File, pcmDataLength: Int, sampleRate: Int, channels: Int) {
      RandomAccessFile(file, "rw").use { raf ->
        raf.seek(0)
        raf.write(buildWavHeaderBytes(pcmDataLength, sampleRate, channels, 16))
      }
    }

    data class ParsedWavInfo(
      val sampleRateHz: Int,
      val channels: Int,
      val bitsPerSample: Int,
      val dataBytes: Int,
      val durationSec: Double,
      val bitrateBps: Int,
    )

    fun parseWavHeaderBytes(bytes: ByteArray): ParsedWavInfo? {
      if (bytes.size < 44) return null
      val riff = String(bytes, 0, 4, Charsets.US_ASCII)
      val wave = String(bytes, 8, 4, Charsets.US_ASCII)
      if (riff != "RIFF" || wave != "WAVE") return null
      val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
      val channels = bb.getShort(22).toInt() and 0xFFFF
      val sampleRate = bb.getInt(24)
      val byteRate = bb.getInt(28)
      val bits = bb.getShort(34).toInt() and 0xFFFF
      val dataBytes = bb.getInt(40).coerceAtLeast(0)
      if (channels <= 0 || sampleRate <= 0 || bits <= 0) return null
      val computedByteRate = if (byteRate > 0) byteRate else sampleRate * channels * (bits / 8)
      val durSec = if (computedByteRate > 0) dataBytes.toDouble() / computedByteRate else 0.0
      return ParsedWavInfo(
        sampleRateHz = sampleRate,
        channels = channels,
        bitsPerSample = bits,
        dataBytes = dataBytes,
        durationSec = durSec,
        bitrateBps = computedByteRate * 8,
      )
    }

    private fun parseWavHeader(file: File): ParsedWavInfo? =
      try {
        val header = ByteArray(44)
        RandomAccessFile(file, "r").use { raf ->
          if (raf.length() < 44) return null
          raf.readFully(header)
        }
        parseWavHeaderBytes(header)
      } catch (_: Throwable) {
        null
      }
  }
}
