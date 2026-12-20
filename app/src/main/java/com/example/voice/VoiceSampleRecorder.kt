package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Real on-device PCM16 WAV microphone recorder for the JARVIS Voice Manager.
 * Writes directly into private app storage (`filesDir/voice_profiles/{male|female}/original/`).
 * Yields cleanly when stopped and updates the WAV RIFF header with exact PCM length.
 */
class VoiceSampleRecorder {
  private var job: Job? = null
  @Volatile private var recording: Boolean = false
  @Volatile private var cancelled: Boolean = false
  @Volatile private var activeFile: File? = null

  val isRecording: Boolean get() = recording

  @SuppressLint("MissingPermission")
  fun startRecording(
    scope: CoroutineScope,
    destFile: File,
    maxDurationSec: Int = 180,
    onAmplitude: (Float) -> Unit,
    onElapsedSec: (Int) -> Unit,
    onCompleted: (File) -> Unit,
    onError: (String) -> Unit,
  ) {
    if (recording) return
    destFile.parentFile?.mkdirs()
    recording = true
    cancelled = false
    activeFile = destFile

    job =
      scope.launch(Dispatchers.IO) {
        val candidateRates = listOf(24_000, 16_000, 44_100)
        var recorder: AudioRecord? = null
        var chosenRate = 24_000
        var minBuf = 0

        for (rate in candidateRates) {
          val bufSize =
            AudioRecord.getMinBufferSize(
              rate,
              AudioFormat.CHANNEL_IN_MONO,
              AudioFormat.ENCODING_PCM_16BIT,
            )
          if (bufSize <= 0) continue
          val attempt =
            try {
              AudioRecord(
                MediaRecorder.AudioSource.MIC,
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize * 2,
              )
            } catch (_: Throwable) {
              null
            }
          if (attempt != null && attempt.state == AudioRecord.STATE_INITIALIZED) {
            recorder = attempt
            chosenRate = rate
            minBuf = bufSize
            break
          } else {
            try { attempt?.release() } catch (_: Throwable) {}
          }
        }

        if (recorder == null) {
          recording = false
          activeFile = null
          onError("মাইক্রোফোন রেকর্ডার শুরু করা যায়নি। অনুমতি ও অন্য অ্যাপের মাইক ব্যবহার যাচাই করুন।")
          return@launch
        }

        var totalBytesWritten = 0
        val startMs = System.currentTimeMillis()
        var lastReportedSec = -1
        val pcmBuf = ByteArray(minBuf.coerceAtLeast(2048))

        try {
          FileOutputStream(destFile).use { out ->
            out.write(VoiceSampleStorage.buildWavHeaderBytes(0, chosenRate, 1, 16))
            recorder.startRecording()

            var consecutiveReadErrors = 0
            while (isActive && recording) {
              val read = recorder.read(pcmBuf, 0, pcmBuf.size)
              if (read < 0) {
                consecutiveReadErrors++
                if (consecutiveReadErrors >= 5) {
                  throw IllegalStateException("AudioRecord read error ($read).")
                }
                continue
              }
              if (read > 0) {
                consecutiveReadErrors = 0
                out.write(pcmBuf, 0, read)
                totalBytesWritten += read

                // Compute normalized RMS amplitude for live meter
                val shortCount = read / 2
                if (shortCount > 0) {
                  val bb = ByteBuffer.wrap(pcmBuf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                  var sumSq = 0.0
                  for (i in 0 until shortCount) {
                    val s = bb.short.toDouble()
                    sumSq += s * s
                  }
                  val rms = sqrt(sumSq / shortCount)
                  onAmplitude((rms / 9000.0).toFloat().coerceIn(0f, 1f))
                }
              }

              val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
              if (elapsedSec != lastReportedSec) {
                lastReportedSec = elapsedSec
                onElapsedSec(elapsedSec)
              }
              if (elapsedSec >= maxDurationSec) {
                recording = false
              }
            }
          }

          if (cancelled || !isActive) {
            destFile.delete()
            onAmplitude(0f)
          } else if (totalBytesWritten > 0) {
            VoiceSampleStorage.updateWavHeaderSizes(destFile, totalBytesWritten, chosenRate, 1)
            onAmplitude(0f)
            onCompleted(destFile)
          } else {
            destFile.delete()
            onError("কোনো অডিও ডেটা রেকর্ড হয়নি।")
          }
        } catch (e: Exception) {
          destFile.delete()
          onError("রেকর্ডিং ত্রুটি: ${e.localizedMessage ?: e.javaClass.simpleName}")
        } finally {
          recording = false
          activeFile = null
          try { recorder.stop() } catch (_: Throwable) {}
          try { recorder.release() } catch (_: Throwable) {}
        }
      }
  }

  fun stopRecording() {
    recording = false
  }

  fun cancelRecording() {
    cancelled = true
    recording = false
    val partial = activeFile
    activeFile = null
    job?.cancel()
    job = null
    try {
      if (partial != null && partial.exists()) partial.delete()
    } catch (_: Throwable) {
    }
  }
}
