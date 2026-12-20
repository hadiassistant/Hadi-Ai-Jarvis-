package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.PlannedActionType
import com.example.model.DeviceOperatorSection
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily

interface DeviceOperatorCallbacks {
  val onSelectSection: (DeviceOperatorSection) -> Unit
  val onLaunchApp: (String) -> Unit
  val onRefreshApps: () -> Unit
  val onQuickSystemControl: (PlannedActionType, String) -> Unit
  val onCaptureScreen: () -> Unit
  val onClickTargetChange: (String) -> Unit
  val onInputTextChange: (String) -> Unit
  val onOpenAccessibilitySettings: () -> Unit
  val onSelectTermuxScript: (String) -> Unit
  val onTermuxCodeChange: (String) -> Unit
  val onTermuxRun: () -> Unit
  val onTermuxRequestDelete: (String) -> Unit
  val onDraftChannelChange: (String) -> Unit
  val onDraftRecipientChange: (String) -> Unit
  val onDraftMessageChange: (String) -> Unit
  val onRequestDraftDispatch: () -> Unit
}

@Composable
fun PhoneOperatorScreen(
  state: ShowroomUiState,
  callbacks: DeviceOperatorCallbacks,
  onNavigateMode: (ShowroomViewMode) -> Unit,
  onClickMic: () -> Unit,
) {
  BackHandler { onNavigateMode(ShowroomViewMode.SHOWROOM_3D) }

  val op = state.deviceOperator

  Box(modifier = Modifier.fillMaxSize()) {
    StarkLabBackdrop(
      orbitYawDeg = 0f,
      orbitPitchDeg = 4f,
      voiceLevel = state.voiceAmplitude,
      ambientAlpha = 1f,
      profile = state.profileSettings,
    )

    Column(
      modifier =
        Modifier.fillMaxSize()
          .statusBarsPadding()
          .navigationBarsPadding()
          .imePadding()
          .padding(horizontal = 14.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(
        modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        // Header Row
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            shape = CircleShape,
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(1.dp, JarvisColors.GoldPrimary),
            modifier =
              Modifier.heightIn(min = 48.dp)
                .clickable { onNavigateMode(ShowroomViewMode.SHOWROOM_3D) }
                .testTag("operator_back_showroom"),
          ) {
            Row(modifier = Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "3D Core", tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(5.dp))
              Text("3D Core", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }

          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
              shape = CircleShape,
              color = JarvisColors.SurfaceElevated,
              border = BorderStroke(0.9.dp, JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onNavigateMode(ShowroomViewMode.AI_CHAT) },
            ) {
              Row(modifier = Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "AI Chat", tint = JarvisColors.GoldBright, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Chat", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
              }
            }

            Surface(
              shape = CircleShape,
              color = JarvisColors.SurfaceElevated,
              border = BorderStroke(0.9.dp, JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onNavigateMode(ShowroomViewMode.HEALTH_DASHBOARD) },
            ) {
              Row(modifier = Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.MonitorHeart, contentDescription = "Phone Health", tint = JarvisColors.GoldBright, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Health", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
              }
            }

            val opMicOn = state.micUiState != com.example.service.MicrophoneUiState.MICROPHONE_OFF
            IconButton(
              onClick = onClickMic,
              modifier =
                Modifier.size(48.dp)
                  .clip(CircleShape)
                  .background(if (opMicOn) JarvisColors.SolarFilament else JarvisColors.SurfaceElevated)
                  .testTag("operator_mic_button"),
            ) {
              Icon(
                Icons.Rounded.Mic,
                contentDescription = "Microphone: ${state.micUiState.label}",
                tint = if (opMicOn) JarvisColors.ObsidianBg else JarvisColors.GoldBright,
              )
            }
          }
        }

        Text(
          text = "REAL ANDROID OPERATOR CONSOLE",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 12.sp,
          fontWeight = FontWeight.Bold,
          letterSpacing = 1.2.sp,
          color = JarvisColors.SolarFilament,
        )

        // 4 Real Section Pills
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          DeviceOperatorSection.entries.forEach { section ->
            val selected = op.activeSection == section
            Surface(
              shape = CircleShape,
              color = if (selected) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
              border = BorderStroke(1.dp, if (selected) JarvisColors.SolarFilament else JarvisColors.BorderGold),
              modifier =
                Modifier.heightIn(min = 48.dp)
                  .clickable { callbacks.onSelectSection(section) }
                  .testTag("operator_tab_${section.name.lowercase()}"),
            ) {
              Row(modifier = Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                  section.icon,
                  contentDescription = section.label,
                  tint = if (selected) JarvisColors.ObsidianBg else JarvisColors.GoldBright,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                  text = section.bnLabel,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
                )
              }
            }
          }
        }

        // Active Section Body
        Column(
          modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          when (op.activeSection) {
            DeviceOperatorSection.LAUNCHER -> LauncherOperatorSection(state, callbacks)
            DeviceOperatorSection.ACCESSIBILITY -> AccessibilityOperatorSection(state, callbacks)
            DeviceOperatorSection.TERMUX -> TermuxOperatorSection(state, callbacks)
            DeviceOperatorSection.MESSAGES -> MessagesOperatorSection(state, callbacks)
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LauncherOperatorSection(
  state: ShowroomUiState,
  callbacks: DeviceOperatorCallbacks,
) {
  var appQuery by remember { mutableStateOf("") }
  val op = state.deviceOperator

  OperatorCard(title = "দ্রুত নেটিভ অ্যাপ ও সিস্টেম কন্ট্রোল") {
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val quickApps =
        listOf(
          "youtube" to "YouTube",
          "telegram" to "Telegram",
          "whatsapp" to "WhatsApp",
          "facebook" to "Facebook",
          "messenger" to "Messenger",
          "termux" to "Termux",
          "chrome" to "Chrome",
          "settings" to "Settings",
          "camera" to "Camera",
        )
      quickApps.forEach { (key, label) ->
        ActionChip(label = label) { callbacks.onLaunchApp(key) }
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      ActionChip("Back") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_GO_BACK, "") }
      ActionChip("Home") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_GO_HOME, "") }
      ActionChip("Recents") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_RECENT_APPS, "") }
      ActionChip("Torch ON") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_FLASHLIGHT, "ON") }
      ActionChip("Torch OFF") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_FLASHLIGHT, "OFF") }
      ActionChip("Wi-Fi Panel") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_WIFI_CONTROL, "") }
      ActionChip("Files") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_OPEN_FILES, "") }
    }
  }

  OperatorCard(title = "ফোনে ইনস্টল থাকা অ্যাপস (${op.installedApps.size})") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedTextField(
        value = appQuery,
        onValueChange = { appQuery = it },
        placeholder = { Text("অ্যাপ খুঁজুন...", fontSize = 12.sp) },
        singleLine = true,
        colors = operatorFieldColors(),
        modifier = Modifier.weight(1f),
      )
      IconButton(
        onClick = callbacks.onRefreshApps,
        modifier = Modifier.size(48.dp).clip(CircleShape).background(JarvisColors.SurfaceElevated),
      ) {
        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Installed Apps", tint = JarvisColors.GoldBright)
      }
    }

    val filtered =
      remember(op.installedApps, appQuery) {
        val q = appQuery.trim().lowercase()
        val list = if (q.isBlank()) op.installedApps else op.installedApps.filter { q in it.label.lowercase() || q in it.packageName.lowercase() }
        list.take(30)
      }
    if (filtered.isEmpty()) {
      Text(
        text = "কোনো ম্যাচিং লঞ্চার অ্যাপ পাওয়া যায়নি।",
        fontSize = 12.sp,
        color = JarvisColors.TextSecondary,
      )
    } else {
      filtered.forEach { entry ->
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .heightIn(min = 48.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(Color.White.copy(alpha = 0.04f))
              .clickable { callbacks.onLaunchApp(entry.packageName) }
              .padding(horizontal = 10.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(entry.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.packageName, fontFamily = JetBrainsMonoFontFamily, fontSize = 10.sp, color = JarvisColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          Text("Launch", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = JarvisColors.GoldBright)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccessibilityOperatorSection(
  state: ShowroomUiState,
  callbacks: DeviceOperatorCallbacks,
) {
  val op = state.deviceOperator
  val snap = op.screenSnapshot
  val enabled = state.deviceTelemetry.accessibilityEnabled

  OperatorCard(title = "অ্যাক্সেসিবিলিটি স্ক্রিন ইন্সপেক্টর ও কন্ট্রোল") {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = if (enabled) "Accessibility: সক্রিয়" else "Accessibility: বন্ধ (সেটিংস থেকে চালু করুন)",
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = if (enabled) Color(0xFF86EFAC) else JarvisColors.AmberWarm,
        modifier = Modifier.weight(1f),
      )
      ActionChip(if (enabled) "Capture Screen" else "Open Settings") {
        if (enabled) callbacks.onCaptureScreen() else callbacks.onOpenAccessibilitySettings()
      }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      ActionChip("Scroll Down") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_SCROLL, "DOWN") }
      ActionChip("Scroll Up") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_SCROLL, "UP") }
      ActionChip("Swipe Left") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_SWIPE, "LEFT") }
      ActionChip("Swipe Right") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_SWIPE, "RIGHT") }
      ActionChip("Item #1") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_CLICK_INDEX, "1") }
      ActionChip("Notification Shade") { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_OPEN_NOTIFICATIONS, "") }
    }

    OutlinedTextField(
      value = op.accessibilityClickTarget,
      onValueChange = callbacks.onClickTargetChange,
      label = { Text("বাটন / টেক্সট নাম (Click বা Long-Press)") },
      singleLine = true,
      colors = operatorFieldColors(),
      modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      ActionChip("Tap Element") {
        if (op.accessibilityClickTarget.isNotBlank()) {
          callbacks.onQuickSystemControl(PlannedActionType.NATIVE_CLICK_UI, op.accessibilityClickTarget)
        }
      }
      ActionChip("Long-Press Element") {
        if (op.accessibilityClickTarget.isNotBlank()) {
          callbacks.onQuickSystemControl(PlannedActionType.NATIVE_LONG_PRESS_UI, op.accessibilityClickTarget)
        }
      }
    }

    if (snap.hasContent) {
      Text(
        text = "সক্রিয় প্যাকেজ: ${snap.foregroundPackage.ifBlank { "Unknown" }} (${snap.capturedAtLabel})",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 10.5.sp,
        color = JarvisColors.SolarFilament,
      )
      if (snap.clickableLabels.isNotEmpty()) {
        Text("ক্লিকযোগ্য উপাদান (ট্যাপ করে ক্লিক করুন):", fontSize = 11.5.sp, color = JarvisColors.TextSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          snap.clickableLabels.take(12).forEach { lbl ->
            ActionChip(lbl) { callbacks.onQuickSystemControl(PlannedActionType.NATIVE_CLICK_UI, lbl) }
          }
        }
      }
      if (snap.visibleTexts.isNotEmpty()) {
        Text(
          text = "স্ক্রিনের লেখা: ${snap.visibleTexts.take(8).joinToString(" • ")}",
          fontSize = 11.sp,
          color = JarvisColors.TextSecondary,
        )
      }
    } else {
      Text(
        text = "অন্য অ্যাপে গিয়ে ভয়েস দিয়ে \"স্ক্রিনে কী আছে পড়ো\" বলুন বা এখান থেকে Capture করুন।",
        fontSize = 11.5.sp,
        color = JarvisColors.TextSecondary,
      )
    }
  }
}

@Composable
private fun TermuxOperatorSection(
  state: ShowroomUiState,
  callbacks: DeviceOperatorCallbacks,
) {
  val op = state.deviceOperator
  val dev = state.deviceTelemetry
  val script = op.activeScriptObj()

  OperatorCard(title = "রিয়েল টার্মাক্স (com.termux.RUN_COMMAND)") {
    val termuxBanner =
      when {
        !dev.termuxInstalled -> "প্রযোজ্য নয় / ইনস্টল নেই: ফোনে Termux অ্যাপ পাওয়া যায়নি (কোড প্রাইভেটভাবে সংরক্ষিত হবে)।"
        !dev.termuxRunCommandGranted -> "অনুমতি প্রয়োজন: com.termux.permission.RUN_COMMAND ১২-ধাপের সেটআপ থেকে অনুমোদন করুন।"
        else -> "Termux প্রস্তুত (আউটপুট TermuxResultReceiver কলব্যাকের মাধ্যমে এখানে দেখাবে)।"
      }
    Text(
      text = termuxBanner,
      fontSize = 11.5.sp,
      fontWeight = FontWeight.Bold,
      color = if (dev.termuxInstalled && dev.termuxRunCommandGranted) Color(0xFF86EFAC) else JarvisColors.AmberWarm,
    )

    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      op.termuxScripts.forEach { file ->
        val selected = file.filename == script.filename
        Surface(
          shape = CircleShape,
          color = if (selected) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
          modifier = Modifier.heightIn(min = 48.dp).clickable { callbacks.onSelectTermuxScript(file.filename) },
        ) {
          Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(file.filename, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary)
          }
        }
      }
    }

    OutlinedTextField(
      value = script.content,
      onValueChange = callbacks.onTermuxCodeChange,
      label = { Text("Python কোড (${script.filename})") },
      minLines = 4,
      maxLines = 8,
      colors = operatorFieldColors(),
      modifier = Modifier.fillMaxWidth(),
    )

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = JarvisColors.GoldPrimary,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = callbacks.onTermuxRun),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
          Icon(Icons.Rounded.PlayArrow, contentDescription = "Run in Termux", tint = JarvisColors.ObsidianBg, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Run in Termux", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = JarvisColors.ObsidianBg)
        }
      }
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF451212),
        border = BorderStroke(1.dp, Color(0xFFF87171).copy(alpha = 0.6f)),
        modifier = Modifier.heightIn(min = 48.dp).clickable { callbacks.onTermuxRequestDelete(script.filename) },
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
          Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete Script", tint = Color(0xFFFECACA), modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Delete", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFECACA))
        }
      }
    }

    Column(
      modifier =
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(Color.Black.copy(alpha = 0.55f))
          .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text("REAL TERMUX LOGS", fontFamily = JetBrainsMonoFontFamily, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.GoldBright)
      op.termuxLogs.takeLast(8).forEach { line ->
        Text(line, fontFamily = JetBrainsMonoFontFamily, fontSize = 10.5.sp, color = JarvisColors.TextSecondary)
      }
    }
  }
}

@Composable
private fun MessagesOperatorSection(
  state: ShowroomUiState,
  callbacks: DeviceOperatorCallbacks,
) {
  val op = state.deviceOperator

  OperatorCard(title = "বার্তা ও সোশ্যাল প্রস্তুতকারক (নিশ্চিতকরণ সুরক্ষিত)") {
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      listOf("SMS", "Telegram", "WhatsApp", "Messenger", "Facebook").forEach { channel ->
        val selected = op.draftChannel.equals(channel, ignoreCase = true)
        Surface(
          shape = CircleShape,
          color = if (selected) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
          modifier = Modifier.heightIn(min = 48.dp).clickable { callbacks.onDraftChannelChange(channel) },
        ) {
          Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(channel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary)
          }
        }
      }
    }

    OutlinedTextField(
      value = op.draftRecipient,
      onValueChange = callbacks.onDraftRecipientChange,
      label = { Text("প্রাপক (নাম বা নম্বর)") },
      singleLine = true,
      colors = operatorFieldColors(),
      modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
      value = op.draftMessageText,
      onValueChange = callbacks.onDraftMessageChange,
      label = { Text("বার্তা / কমেন্ট / পোস্ট লিখুন") },
      minLines = 2,
      maxLines = 4,
      colors = operatorFieldColors(),
      modifier = Modifier.fillMaxWidth(),
    )
    Surface(
      shape = RoundedCornerShape(12.dp),
      color = JarvisColors.GoldPrimary,
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = callbacks.onRequestDraftDispatch),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Prepare Message", tint = JarvisColors.ObsidianBg, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("Prepare / Send via ${op.draftChannel} (Confirm)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = JarvisColors.ObsidianBg)
      }
    }
  }

  OperatorCard(title = "লাইভ এসএমএস ইনবক্স (${state.liveSmsInbox.size}) ও নোটিফিকেশন (${state.capturedNotifications.size})") {
    if (state.liveSmsInbox.isEmpty()) {
      Text(
        text =
          if (state.deviceTelemetry.readSmsGranted) "এসএমএস ইনবক্স খালি।"
          else "এসএমএস দেখার জন্য ১২-ধাপের সেটআপ থেকে SMS অনুমতি দিন।",
        fontSize = 11.5.sp,
        color = JarvisColors.TextSecondary,
      )
    } else {
      state.liveSmsInbox.take(4).forEach { sms ->
        Column(
          modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.04f)).padding(8.dp),
        ) {
          Text("${sms.sender} • ${sms.dateLabel}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = JarvisColors.SolarFilament)
          Text(sms.body, fontSize = 11.5.sp, color = JarvisColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
    }

    if (state.capturedNotifications.isNotEmpty()) {
      Spacer(modifier = Modifier.height(4.dp))
      state.capturedNotifications.take(4).forEach { n ->
        Column(
          modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.04f)).padding(8.dp),
        ) {
          Text("${n.appLabel}: ${n.title}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = JarvisColors.GoldBright)
          Text(n.text, fontSize = 11.5.sp, color = JarvisColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
private fun OperatorCard(
  title: String,
  content: @Composable () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = Color(0xFF151008).copy(alpha = 0.92f),
    border = BorderStroke(1.dp, JarvisColors.BorderGold),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Rounded.AccessibilityNew, contentDescription = null, tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
        Text(title, fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = JarvisColors.SolarFilament)
      }
      content()
    }
  }
}

@Composable
private fun ActionChip(
  label: String,
  onClick: () -> Unit,
) {
  Surface(
    shape = CircleShape,
    color = JarvisColors.SurfaceElevated,
    border = BorderStroke(0.9.dp, JarvisColors.BorderGold),
    modifier = Modifier.heightIn(min = 48.dp).clickable(onClick = onClick),
  ) {
    Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
      Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
    }
  }
}

@Composable
private fun operatorFieldColors() =
  OutlinedTextFieldDefaults.colors(
    focusedBorderColor = JarvisColors.GoldBright,
    unfocusedBorderColor = JarvisColors.BorderGold,
    focusedTextColor = JarvisColors.TextPrimary,
    unfocusedTextColor = JarvisColors.TextPrimary,
    focusedLabelColor = JarvisColors.GoldBright,
    unfocusedLabelColor = JarvisColors.TextSecondary,
  )
