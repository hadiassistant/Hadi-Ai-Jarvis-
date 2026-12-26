package com.example.audio

import com.example.service.LocalAudioWakeEngine
import com.example.voice.GeminiAiVoiceProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Complete utterance assembled from a single continuous AudioRecord capture stream:
 * [preRollSamples] captured BEFORE VAD crossed threshold + all live speech frames + trailing silence tail.
 */
data class CapturedPcmUtterance(
  val wavBytes: ByteArray,
  val pcmSampleCount: Int,
  val preRollSampleCount: Int,
  val voicedDurationMs: Long,
  val totalDurationMs: Long,
  val sampleRateHz: Int = LocalAudioWakeEngine.SAMPLE_RATE_HZ,
  val rms: Double = 0.0,
  val peakAmplitude: Int = 0,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is CapturedPcmUtterance) return false
    return wavBytes.contentEquals(other.wavBytes) &&
      pcmSampleCount == other.pcmSampleCount &&
      preRollSampleCount == other.preRollSampleCount &&
      voicedDurationMs == other.voicedDurationMs &&
      totalDurationMs == other.totalDurationMs &&
      sampleRateHz == other.sampleRateHz &&
      rms == other.rms &&
      peakAmplitude == other.peakAmplitude
  }

  override fun hashCode(): Int {
    var result = wavBytes.contentHashCode()
    result = 31 * result + pcmSampleCount
    result = 31 * result + preRollSampleCount
    result = 31 * result + voicedDurationMs.hashCode()
    result = 31 * result + totalDurationMs.hashCode()
    result = 31 * result + sampleRateHz
    result = 31 * result + rms.hashCode()
    result = 31 * result + peakAmplitude
    return result
  }
}

/**
 * Pure Kotlin, zero-allocation-friendly PCM-16 mono ring buffer & utterance endpointing state machine.
 *
 * Guarantees the opening syllables of every spoken phrase ("JARVIS", "YouTube খোলো", "Open YouTube",
 * "Tell me a story") are preserved intact because:
 * 1. While idle in standby, incoming PCM frames stay strictly in a local RAM circular ring buffer
 *    covering the last [preRollMs] milliseconds (zero cloud upload in standby).
 * 2. The moment VAD detects sustained speech ([triggerHoldMs]), ALL buffered pre-roll samples are
 *    copied to the front of the utterance buffer BEFORE live frames continue appending from the
 *    exact same continuous AudioRecord stream (no teardown, no restart, no lost audio).
 * 3. Capture finishes cleanly after [endSilenceMs] of trailing quiet or at [maxUtteranceMs], wraps
 *    the complete PCM-16 stream into a standard 44-byte RIFF/WAVE payload, and immediately resets
 *    to standby ring-buffering without stopping hardware capture.
 */
class PcmPreRollUtteranceAssembler(
  val sampleRateHz: Int = LocalAudioWakeEngine.SAMPLE_RATE_HZ,
  val preRollMs: Long = DEFAULT_PRE_ROLL_MS,
  val triggerHoldMs: Long = DEFAULT_TRIGGER_HOLD_MS,
  val endSilenceMs: Long = DEFAULT_END_SILENCE_MS,
  val maxUtteranceMs: Long = DEFAULT_MAX_UTTERANCE_MS,
  val minVoicedMs: Long = DEFAULT_MIN_VOICED_MS,
) {
  enum class State {
    IDLE_PRE_ROLL,
    CAPTURING_UTTERANCE,
  }

  private val preRollCapacitySamples = ((sampleRateHz * preRollMs) / 1000L).toInt().coerceAtLeast(1)
  private val maxUtteranceSamples = ((sampleRateHz * maxUtteranceMs) / 1000L).toInt().coerceAtLeast(preRollCapacitySamples)

  private val preRollRing = ShortArray(preRollCapacitySamples)
  private var ringWritePos = 0
  private var ringCount = 0

  private var utteranceSamples = ShortArray(0)
  private var utteranceLength = 0
  private var capturedPreRollSamples = 0
  private var consecutiveSpeechMs = 0L
  private var consecutiveSilenceMs = 0L
  private var totalVoicedMs = 0L

  var state: State = State.IDLE_PRE_ROLL
    private set

  val currentPreRollSampleCount: Int
    get() = ringCount

  val currentUtteranceSampleCount: Int
    get() = utteranceLength

  fun reset() {
    ringWritePos = 0
    ringCount = 0
    utteranceLength = 0
    capturedPreRollSamples = 0
    consecutiveSpeechMs = 0L
    consecutiveSilenceMs = 0L
    totalVoicedMs = 0L
    state = State.IDLE_PRE_ROLL
  }

  /**
   * Feeds one PCM-16 mono frame from the continuous AudioRecord loop.
   *
   * @return a complete [CapturedPcmUtterance] only when a real spoken utterance finishes cleanly,
   *   otherwise null while continuing to buffer pre-roll or active speech.
   */
  fun processFrame(
    samples: ShortArray,
    count: Int,
    isSpeechLike: Boolean,
  ): CapturedPcmUtterance? {
    if (count <= 0) return null
    val safeCount = count.coerceAtMost(samples.size)
    val frameMs = (safeCount * 1000L) / sampleRateHz

    return when (state) {
      State.IDLE_PRE_ROLL -> {
        appendToPreRoll(samples, safeCount)
        if (isSpeechLike) {
          consecutiveSpeechMs += frameMs
          totalVoicedMs += frameMs
          if (consecutiveSpeechMs >= triggerHoldMs) {
            beginUtteranceFromPreRoll()
          }
        } else {
          consecutiveSpeechMs = (consecutiveSpeechMs - frameMs / 2).coerceAtLeast(0L)
          if (consecutiveSpeechMs == 0L) {
            totalVoicedMs = 0L
          }
        }
        null
      }

      State.CAPTURING_UTTERANCE -> {
        appendToUtterance(samples, safeCount)
        if (isSpeechLike) {
          totalVoicedMs += frameMs
          consecutiveSilenceMs = 0L
        } else {
          consecutiveSilenceMs += frameMs
        }
        val reachedEndSilence = consecutiveSilenceMs >= endSilenceMs
        val reachedMaxCap = utteranceLength >= maxUtteranceSamples
        if (reachedEndSilence || reachedMaxCap) {
          finalizeUtterance()
        } else {
          null
        }
      }
    }
  }

  /**
   * Explicitly flushes an in-progress utterance (e.g., if hardware stops right after user spoke).
   */
  fun flushPendingIfSpeech(): CapturedPcmUtterance? {
    if (state != State.CAPTURING_UTTERANCE) return null
    return finalizeUtterance()
  }

  private fun appendToPreRoll(samples: ShortArray, count: Int) {
    for (i in 0 until count) {
      preRollRing[ringWritePos] = samples[i]
      ringWritePos = (ringWritePos + 1) % preRollCapacitySamples
      if (ringCount < preRollCapacitySamples) ringCount++
    }
  }

  private fun beginUtteranceFromPreRoll() {
    val initialCap = (ringCount + sampleRateHz * 4).coerceAtMost(maxUtteranceSamples)
    if (utteranceSamples.size < initialCap) {
      utteranceSamples = ShortArray(initialCap)
    }
    utteranceLength = 0
    capturedPreRollSamples = ringCount
    if (ringCount > 0) {
      val readStart =
        if (ringCount < preRollCapacitySamples) 0 else ringWritePos
      for (i in 0 until ringCount) {
        val idx = (readStart + i) % preRollCapacitySamples
        utteranceSamples[utteranceLength++] = preRollRing[idx]
      }
    }
    // Clear pre-roll ring so it won't repeat if reset later
    ringWritePos = 0
    ringCount = 0
    consecutiveSilenceMs = 0L
    state = State.CAPTURING_UTTERANCE
  }

  private fun appendToUtterance(samples: ShortArray, count: Int) {
    val remainingCapacity = maxUtteranceSamples - utteranceLength
    if (remainingCapacity <= 0) return
    val toCopy = count.coerceAtMost(remainingCapacity)
    val needed = utteranceLength + toCopy
    if (needed > utteranceSamples.size) {
      val grown = (utteranceSamples.size * 2).coerceAtLeast(needed).coerceAtMost(maxUtteranceSamples)
      utteranceSamples = utteranceSamples.copyOf(grown)
    }
    samples.copyInto(utteranceSamples, destinationOffset = utteranceLength, startIndex = 0, endIndex = toCopy)
    utteranceLength += toCopy
  }

  private fun finalizeUtterance(): CapturedPcmUtterance? {
    val sampleCount = utteranceLength
    val preRollCount = capturedPreRollSamples
    val voicedMs = totalVoicedMs
    val totalMs = (sampleCount * 1000L) / sampleRateHz

    val (rms, peak) = computeEnergy(utteranceSamples, sampleCount)
    val emitted =
      if (sampleCount <= 0 || voicedMs < minVoicedMs || peak <= MIN_NON_SILENT_PEAK || rms <= MIN_NON_SILENT_RMS) {
        null
      } else {
        val pcmBytes = shortsToLittleEndianBytes(utteranceSamples, sampleCount)
        val wav = GeminiAiVoiceProvider.wrapPcm16MonoAsWav(pcmBytes, sampleRateHz = sampleRateHz)
        if (!isValidPcmWav(wav, expectedSampleRateHz = sampleRateHz)) {
          null
        } else {
          CapturedPcmUtterance(
            wavBytes = wav,
            pcmSampleCount = sampleCount,
            preRollSampleCount = preRollCount,
            voicedDurationMs = voicedMs,
            totalDurationMs = totalMs,
            sampleRateHz = sampleRateHz,
            rms = rms,
            peakAmplitude = peak,
          )
        }
      }

    // Reset immediately back to local pre-roll ring buffer while AudioRecord keeps running!
    reset()
    return emitted
  }

  companion object {
    const val DEFAULT_PRE_ROLL_MS = 1000L
    const val DEFAULT_TRIGGER_HOLD_MS = 192L
    const val DEFAULT_END_SILENCE_MS = 1200L
    const val DEFAULT_MAX_UTTERANCE_MS = 12_000L
    const val DEFAULT_MIN_VOICED_MS = 192L
    const val MIN_NON_SILENT_PEAK = 80
    const val MIN_NON_SILENT_RMS = 15.0

    fun computeEnergy(samples: ShortArray, count: Int): Pair<Double, Int> {
      val safeCount = count.coerceIn(0, samples.size)
      if (safeCount == 0) return 0.0 to 0
      var sumSq = 0.0
      var peak = 0
      for (i in 0 until safeCount) {
        val v = samples[i].toInt()
        val av = kotlin.math.abs(v)
        if (av > peak) peak = av
        sumSq += v.toDouble() * v.toDouble()
      }
      return kotlin.math.sqrt(sumSq / safeCount) to peak
    }

    fun isValidPcmWav(wavBytes: ByteArray, expectedSampleRateHz: Int? = null): Boolean {
      if (wavBytes.size < 44 + 640) return false
      if (!GeminiAiVoiceProvider.isRiffWave(wavBytes)) return false
      val header = ByteBuffer.wrap(wavBytes, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
      val riffChunkSize = header.getInt(4)
      val audioFormat = header.getShort(20).toInt()
      val channels = header.getShort(22).toInt()
      val sampleRate = header.getInt(24)
      val bitsPerSample = header.getShort(34).toInt()
      val dataSize = header.getInt(40)
      if (audioFormat != 1 || channels != 1 || bitsPerSample != 16) return false
      if (dataSize <= 0 || dataSize % 2 != 0 || 44 + dataSize != wavBytes.size) return false
      if (riffChunkSize != 36 + dataSize) return false
      if (expectedSampleRateHz != null && sampleRate != expectedSampleRateHz) return false
      return true
    }

    fun shortsToLittleEndianBytes(samples: ShortArray, count: Int): ByteArray {
      val safeCount = count.coerceIn(0, samples.size)
      val buf = ByteBuffer.allocate(safeCount * 2).order(ByteOrder.LITTLE_ENDIAN)
      for (i in 0 until safeCount) {
        buf.putShort(samples[i])
      }
      return buf.array()
    }

    fun littleEndianWavToSamples(wavBytes: ByteArray): ShortArray {
      val pcmOffset = if (GeminiAiVoiceProvider.isRiffWave(wavBytes) && wavBytes.size > 44) 44 else 0
      val pcmLen = (wavBytes.size - pcmOffset).coerceAtLeast(0)
      val sampleCount = pcmLen / 2
      val out = ShortArray(sampleCount)
      val bb = ByteBuffer.wrap(wavBytes, pcmOffset, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
      for (i in 0 until sampleCount) {
        out[i] = bb.short
      }
      return out
    }
  }
}
