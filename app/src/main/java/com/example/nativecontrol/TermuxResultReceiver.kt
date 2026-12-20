package com.example.nativecontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TermuxExecutionOutcome(
  val id: String,
  val exitCode: Int,
  val stdout: String,
  val stderr: String,
  val errorMessage: String,
  val timestampLabel: String,
) {
  fun formatLogSummary(): String =
    buildString {
      append("[$timestampLabel] Termux exit=$exitCode")
      if (stdout.isNotBlank()) append("\nstdout: ${stdout.trim()}")
      if (stderr.isNotBlank()) append("\nstderr: ${stderr.trim()}")
      if (errorMessage.isNotBlank()) append("\nerr: ${errorMessage.trim()}")
      if (stdout.isBlank() && stderr.isBlank() && errorMessage.isBlank()) {
        append(" (no stdout/stderr output)")
      }
    }
}

/**
 * Receives genuine asynchronous execution output (`stdout`, `stderr`, `exitCode`, `errmsg`)
 * returned by Termux's `RunCommandService` via `com.termux.RUN_COMMAND_PENDING_INTENT`.
 */
class TermuxResultReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    if (intent == null) return
    val resultBundle = intent.getBundleExtra("result") ?: return
    val stdout = resultBundle.getString("stdout").orEmpty()
    val stderr = resultBundle.getString("stderr").orEmpty()
    val exitCode = resultBundle.getInt("exitCode", -1)
    val errMsg = resultBundle.getString("errmsg").orEmpty()
    val timeStr = SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date())

    _latestResult.value =
      TermuxExecutionOutcome(
        id = "${System.currentTimeMillis()}",
        exitCode = exitCode,
        stdout = stdout,
        stderr = stderr,
        errorMessage = errMsg,
        timestampLabel = timeStr,
      )
  }

  companion object {
    private val _latestResult = MutableStateFlow<TermuxExecutionOutcome?>(null)
    val latestResult: StateFlow<TermuxExecutionOutcome?> = _latestResult.asStateFlow()
  }
}
