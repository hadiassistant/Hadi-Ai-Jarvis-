package com.example.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.ui.graphics.vector.ImageVector

enum class DeviceOperatorSection(
  val label: String,
  val bnLabel: String,
  val icon: ImageVector,
) {
  LAUNCHER("Apps & Intents", "অ্যাপস ও কন্ট্রোল", Icons.Rounded.Apps),
  ACCESSIBILITY("Screen Inspector", "স্ক্রিন ও অ্যাক্সেসিবিলিটি", Icons.Rounded.AccessibilityNew),
  TERMUX("Termux Shell", "টার্মাক্স শেল", Icons.Rounded.Terminal),
  MESSAGES("SMS & Social", "মেসেজ ও নোটিফিকেশন", Icons.Rounded.Sms),
}

data class InstalledAppSummary(
  val label: String,
  val packageName: String,
)

data class ScreenSnapshotSummary(
  val foregroundPackage: String = "",
  val visibleTexts: List<String> = emptyList(),
  val clickableLabels: List<String> = emptyList(),
  val editableFields: List<String> = emptyList(),
  val capturedAtLabel: String = "",
) {
  val hasContent: Boolean
    get() = foregroundPackage.isNotBlank() || visibleTexts.isNotEmpty() || clickableLabels.isNotEmpty()

  fun toAiContextString(): String {
    if (!hasContent) return "No active external screen snapshot captured yet."
    return buildString {
      if (foregroundPackage.isNotBlank()) append("Package: $foregroundPackage")
      if (clickableLabels.isNotEmpty()) {
        if (isNotEmpty()) append(" | ")
        append("Clickable: ${clickableLabels.take(12).joinToString(", ")}")
      }
      if (editableFields.isNotEmpty()) {
        if (isNotEmpty()) append(" | ")
        append("Inputs: ${editableFields.take(5).joinToString(", ")}")
      }
      if (visibleTexts.isNotEmpty()) {
        if (isNotEmpty()) append(" | ")
        append("Text: ${visibleTexts.take(10).joinToString(" / ")}")
      }
    }
  }
}

data class TermuxScriptFile(
  val filename: String,
  val content: String,
  val lastRunOutput: String = "",
)

data class DeviceOperatorState(
  val activeSection: DeviceOperatorSection = DeviceOperatorSection.LAUNCHER,
  val installedApps: List<InstalledAppSummary> = emptyList(),
  val screenSnapshot: ScreenSnapshotSummary = ScreenSnapshotSummary(),
  val accessibilityClickTarget: String = "",
  val accessibilityInputText: String = "",
  val lastLaunchedApp: String = "",
  val lastYouTubeQuery: String = "",
  val lastYouTubeStatus: String = "Standby",
  val lastTelegramRecipient: String = "",
  val lastTelegramStatus: String = "Ready",
  val draftChannel: String = "SMS",
  val draftRecipient: String = "",
  val draftMessageText: String = "",
  val termuxScripts: List<TermuxScriptFile> = defaultTermuxScripts(),
  val activeTermuxScript: String = "jarvis_hello.py",
  val termuxLogs: List<String> =
    listOf(
      "JARVIS Real Termux Operator ready (com.termux.RUN_COMMAND).",
      "Press Run to dispatch real Python execution to Termux with output callback.",
    ),
) {
  fun activeScriptObj(): TermuxScriptFile =
    termuxScripts.firstOrNull { it.filename == activeTermuxScript } ?: termuxScripts.first()
}

fun defaultTermuxScripts(): List<TermuxScriptFile> =
  listOf(
    TermuxScriptFile(
      filename = "jarvis_hello.py",
      content =
        """
        import platform, datetime
        print("JARVIS Python:", platform.python_version())
        print("Time:", datetime.datetime.now().strftime("%H:%M:%S"))
        """.trimIndent(),
      lastRunOutput = "",
    )
  )
