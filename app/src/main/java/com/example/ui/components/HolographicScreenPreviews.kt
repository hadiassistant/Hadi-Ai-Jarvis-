package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AiProcessingStage
import com.example.model.DesignStyleVariant
import com.example.model.ShowroomScreenId
import com.example.model.ShowroomUiState
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

interface PreviewInteractionCallbacks {
  val onRefreshTelemetry: () -> Unit
  val onToggleSmsRead: () -> Unit
  val onToggleMic: () -> Unit
  val onSetYouTubeAction: (String) -> Unit
  val onToggleTelegramSent: () -> Unit
}

private fun glowingTextStyle(accent: Color, fontSizeSp: Float, bold: Boolean = true) =
  TextStyle(
    fontFamily = JetBrainsMonoFontFamily,
    fontSize = fontSizeSp.sp,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
    color = accent,
    shadow = Shadow(color = accent.copy(alpha = 0.65f), offset = Offset(0f, 0f), blurRadius = 10f),
  )

@Composable
fun HolographicScreenCard(
  screen: ShowroomScreenId,
  variant: DesignStyleVariant,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
  modifier: Modifier = Modifier,
) {
  val glassAlpha = if (interactive) 0.86f else 0.54f
  val voiceBoost = (state.voiceAmplitude * 0.18f).coerceIn(0f, 0.18f)

  val frameBg =
    when (variant) {
      DesignStyleVariant.STARK_GOLD ->
        Brush.verticalGradient(
          listOf(
            Color(0xFF3E2B0D).copy(alpha = (glassAlpha + 0.14f).coerceAtMost(0.95f)),
            Color(0xFF140D05).copy(alpha = glassAlpha),
          )
        )
      DesignStyleVariant.OBSIDIAN_GLASS ->
        Brush.verticalGradient(
          listOf(
            JarvisColors.GlassTitanium.copy(alpha = (glassAlpha + 0.10f).coerceAtMost(0.94f)),
            Color(0xFF0A0D13).copy(alpha = glassAlpha),
          )
        )
      DesignStyleVariant.AMBER_WIREFRAME ->
        Brush.verticalGradient(
          listOf(
            Color(0xFF1F1406).copy(alpha = glassAlpha * 0.88f),
            Color(0xFF090603).copy(alpha = glassAlpha * 0.92f),
          )
        )
    }

  val frameBorder =
    when (variant) {
      DesignStyleVariant.STARK_GOLD -> JarvisColors.SolarFilament
      DesignStyleVariant.OBSIDIAN_GLASS -> JarvisColors.GlassGoldRim
      DesignStyleVariant.AMBER_WIREFRAME -> JarvisColors.WireframeAmber
    }

  val accent =
    when (variant) {
      DesignStyleVariant.STARK_GOLD -> JarvisColors.GoldBright
      DesignStyleVariant.OBSIDIAN_GLASS -> JarvisColors.GlassGoldRim
      DesignStyleVariant.AMBER_WIREFRAME -> JarvisColors.WireframeAmber
    }

  val isLiveSource =
    when (screen) {
      ShowroomScreenId.BATTERY_STATUS -> state.deviceTelemetry.batteryAvailable
      ShowroomScreenId.NETWORK_STATUS -> true
      ShowroomScreenId.DEVICE_STATUS -> true
      ShowroomScreenId.VOICE_ASSISTANT -> state.micListeningActive
      ShowroomScreenId.ACTIVE_TASK_MONITOR -> true
      ShowroomScreenId.AI_PROCESSING -> true
      ShowroomScreenId.NOTIFICATION_CENTER -> state.deviceTelemetry.notificationListenerEnabled
      ShowroomScreenId.SMS_MONITOR ->
        state.deviceTelemetry.readSmsGranted || state.capturedNotifications.any { it.isSmsLike }
      ShowroomScreenId.YOUTUBE_ACTIVITY,
      ShowroomScreenId.TELEGRAM_ACTIVITY -> false
    }

  val cornerRadius = if (interactive) 20.dp else 14.dp
  val innerPad = if (interactive) 14.dp else 9.dp

  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(cornerRadius))
        .background(frameBg)
        .border(
          width = if (interactive) 1.5.dp else 1.15.dp,
          brush =
            Brush.linearGradient(
              listOf(
                frameBorder.copy(alpha = (0.88f + voiceBoost).coerceAtMost(1f)),
                JarvisColors.GoldPrimary.copy(alpha = 0.42f),
                frameBorder.copy(alpha = (0.86f + voiceBoost).coerceAtMost(1f)),
              )
            ),
          shape = RoundedCornerShape(cornerRadius),
        ),
  ) {
    // Subtle corner brackets & inner golden glass sheen
    Canvas(modifier = Modifier.fillMaxSize()) {
      val w = size.width
      val h = size.height
      drawRect(
        brush =
          Brush.linearGradient(
            listOf(
              JarvisColors.SolarFilament.copy(alpha = 0.12f + voiceBoost * 0.45f),
              Color.Transparent,
              JarvisColors.GoldPrimary.copy(alpha = 0.08f),
            )
          )
      )
      val tick = if (interactive) 12.dp.toPx() else 8.dp.toPx()
      val stroke = if (interactive) 1.6.dp.toPx() else 1.2.dp.toPx()
      val cornerColor = JarvisColors.SolarFilament.copy(alpha = 0.92f)
      drawLine(cornerColor, Offset(4f, 4f), Offset(4f + tick, 4f), stroke)
      drawLine(cornerColor, Offset(4f, 4f), Offset(4f, 4f + tick), stroke)
      drawLine(cornerColor, Offset(w - 4f, h - 4f), Offset(w - 4f - tick, h - 4f), stroke)
      drawLine(cornerColor, Offset(w - 4f, h - 4f), Offset(w - 4f, h - 4f - tick), stroke)
    }

    Column(modifier = Modifier.fillMaxSize().padding(innerPad)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Icon(
            imageVector = screen.icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(if (interactive) 18.dp else 13.dp),
          )
          Spacer(modifier = Modifier.width(if (interactive) 6.dp else 4.dp))
          Text(
            text = "${screen.number.toString().padStart(2, '0')} ${screen.shortLabel.uppercase()}",
            style = glowingTextStyle(JarvisColors.SolarFilament, if (interactive) 11.5f else 8.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        Box(
          modifier =
            Modifier.clip(CircleShape)
              .background(
                if (isLiveSource) accent.copy(alpha = 0.22f)
                else Color.White.copy(alpha = 0.08f)
              )
              .border(
                0.6.dp,
                if (isLiveSource) accent.copy(alpha = 0.8f) else JarvisColors.TextMuted.copy(alpha = 0.4f),
                CircleShape,
              )
              .padding(horizontal = if (interactive) 7.dp else 4.dp, vertical = 1.5.dp),
        ) {
          Text(
            text = if (isLiveSource) "LIVE" else "PREVIEW",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = if (interactive) 8.5.sp else 5.8.sp,
            fontWeight = FontWeight.Bold,
            color = if (isLiveSource) JarvisColors.SolarFilament else JarvisColors.TextSecondary,
          )
        }
      }

      Spacer(modifier = Modifier.height(if (interactive) 7.dp else 4.dp))
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .height(0.7.dp)
            .background(
              Brush.horizontalGradient(listOf(accent.copy(alpha = 0.65f), Color.Transparent))
            )
      )
      Spacer(modifier = Modifier.height(if (interactive) 9.dp else 5.dp))

      Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        when (screen) {
          ShowroomScreenId.BATTERY_STATUS ->
            BatteryStatusTab(accent, state, interactive, callbacks)
          ShowroomScreenId.NETWORK_STATUS ->
            NetworkStatusTab(accent, state, interactive, callbacks)
          ShowroomScreenId.SMS_MONITOR ->
            SmsMonitorTab(accent, state, interactive, callbacks)
          ShowroomScreenId.NOTIFICATION_CENTER ->
            NotificationCenterTab(accent, state, interactive, callbacks)
          ShowroomScreenId.DEVICE_STATUS ->
            DeviceStatusTab(accent, state, interactive, callbacks)
          ShowroomScreenId.VOICE_ASSISTANT ->
            VoiceAssistantTab(accent, state, interactive, callbacks)
          ShowroomScreenId.YOUTUBE_ACTIVITY ->
            YouTubeActivityTab(accent, state, interactive, callbacks)
          ShowroomScreenId.TELEGRAM_ACTIVITY ->
            TelegramActivityTab(accent, state, interactive, callbacks)
          ShowroomScreenId.ACTIVE_TASK_MONITOR ->
            ActiveTaskMonitorTab(accent, state, interactive)
          ShowroomScreenId.AI_PROCESSING ->
            AiProcessingTab(accent, state, interactive, callbacks)
        }
      }
    }
  }
}

@Composable
private fun BatteryStatusTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val bat = state.deviceTelemetry
  val pctText = if (bat.batteryAvailable) "${bat.batteryPercent}%" else "N/A"
  val pctProgress = if (bat.batteryAvailable) bat.batteryPercent / 100f else 0f

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Bottom,
    ) {
      Text(
        text = pctText,
        style = glowingTextStyle(JarvisColors.SolarFilament, if (interactive) 32f else 19f),
      )
      Text(
        text = if (bat.batteryAvailable) "${bat.batteryTempC}°C" else "--",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = if (interactive) 12.sp else 8.sp,
        color = JarvisColors.TextPrimary,
      )
    }

    LinearProgressIndicator(
      progress = { pctProgress },
      color = accent,
      trackColor = Color.White.copy(alpha = 0.12f),
      modifier = Modifier.fillMaxWidth().height(if (interactive) 8.dp else 4.dp).clip(CircleShape),
    )

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = bat.batteryChargeSource.uppercase(),
        style = glowingTextStyle(accent, if (interactive) 11f else 7.4f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "Health: ${bat.batteryHealth}",
        fontSize = if (interactive) 12.sp else 7.4.sp,
        color = JarvisColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (interactive && callbacks != null) {
      HoloActionPill(
        label = "Refresh Hardware Telemetry",
        accent = accent,
        onClick = callbacks.onRefreshTelemetry,
      )
    }
  }
}

@Composable
private fun NetworkStatusTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val net = state.deviceTelemetry
  val barCount = if (!net.networkConnected) 0 else if (net.networkDownMbps > 40) 5 else 3

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = net.networkType.uppercase(),
        style = glowingTextStyle(JarvisColors.SolarFilament, if (interactive) 20f else 11f),
        maxLines = 1,
      )
      Text(
        text = net.networkSignalLabel,
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = if (interactive) 10.sp else 6.8.sp,
        color = accent,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(if (interactive) 6.dp else 3.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      val heights = listOf(0.32f, 0.48f, 0.66f, 0.84f, 1.0f)
      heights.forEachIndexed { idx, h ->
        val active = idx < barCount
        Box(
          modifier =
            Modifier.weight(1f)
              .height((if (interactive) 28 else 14).dp * h)
              .clip(RoundedCornerShape(2.dp))
              .background(if (active) accent else Color.White.copy(alpha = 0.14f))
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text =
          if (net.networkConnected) "Link ↓${net.networkDownMbps} ↑${net.networkUpMbps} Mbps"
          else "No Internet Connection",
        style = glowingTextStyle(accent, if (interactive) 11f else 7.2f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = if (net.networkConnected) "Android Connectivity Active" else "Network Offline",
        fontSize = if (interactive) 11.5.sp else 7.sp,
        color = JarvisColors.TextPrimary,
        maxLines = 1,
      )
    }

    if (interactive && callbacks != null) {
      HoloActionPill(
        label = "Poll Network Capabilities",
        accent = accent,
        onClick = callbacks.onRefreshTelemetry,
      )
    }
  }
}

@Composable
private fun SmsMonitorTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val deviceSms = state.liveSmsInbox.firstOrNull()
  val liveSms = state.capturedNotifications.firstOrNull { it.isSmsLike }
  val header =
    when {
      deviceSms != null -> "LIVE DEVICE SMS"
      liveSms != null -> "LIVE SMS ALERT"
      state.deviceTelemetry.readSmsGranted -> "SMS READY (${state.liveSmsCount})"
      state.deviceTelemetry.notificationListenerEnabled -> "LIVE SMS • LISTENING"
      else -> "GRANT SMS IN SETUP"
    }

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Text(
      text = header,
      style = glowingTextStyle(accent, if (interactive) 12f else 7.2f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Column(
      modifier =
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(Color.Black.copy(alpha = 0.30f))
          .border(0.6.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
          .padding(if (interactive) 10.dp else 5.dp),
      verticalArrangement = Arrangement.spacedBy(if (interactive) 5.dp else 2.dp),
    ) {
      Text(
        text = deviceSms?.sender ?: liveSms?.title ?: "No Device SMS Captured",
        style = glowingTextStyle(JarvisColors.SolarFilament, if (interactive) 11f else 7.2f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text =
          deviceSms?.body
            ?: liveSms?.text
            ?: "Authorize SMS or Notification Access in Setup for live SMS",
        fontSize = if (interactive) 11.sp else 6.8.sp,
        color = JarvisColors.TextSecondary,
        maxLines = if (interactive) 2 else 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (interactive && callbacks != null) {
      HoloActionPill(
        label = "Refresh Device SMS",
        accent = accent,
        onClick = callbacks.onToggleSmsRead,
      )
    }
  }
}

@Composable
private fun NotificationCenterTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val listenerActive = state.deviceTelemetry.notificationListenerEnabled
  val latestNotif = state.capturedNotifications.firstOrNull()

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Text(
      text =
        if (listenerActive) "LISTENER LINKED (${state.capturedNotifications.size})"
        else "LISTENER NOT LINKED",
      style = glowingTextStyle(JarvisColors.SolarFilament, if (interactive) 12.5f else 7.4f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Column(
      modifier =
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(Color.Black.copy(alpha = 0.28f))
          .padding(if (interactive) 10.dp else 5.dp),
      verticalArrangement = Arrangement.spacedBy(if (interactive) 5.dp else 2.dp),
    ) {
      Text(
        text =
          when {
            latestNotif != null -> "${latestNotif.appLabel}: ${latestNotif.title}"
            listenerActive -> "Notification Access: Granted"
            else -> "Notification Access: Disabled"
          },
        fontSize = if (interactive) 11.5.sp else 7.2.sp,
        fontWeight = FontWeight.Bold,
        color = JarvisColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text =
          when {
            latestNotif != null -> latestNotif.text
            listenerActive -> "Listening for incoming device notifications"
            else -> "Enable Notification Access in Profile -> Security"
          },
        fontSize = if (interactive) 11.sp else 6.8.sp,
        color = JarvisColors.TextSecondary,
        maxLines = if (interactive) 2 else 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (interactive && callbacks != null) {
      HoloActionPill(
        label = "Re-check Notification Listener",
        accent = accent,
        onClick = callbacks.onRefreshTelemetry,
      )
    }
  }
}

@Composable
private fun DeviceStatusTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val dev = state.deviceTelemetry
  val storageFrac =
    if (dev.storageTotalGb > 0f) (dev.storageUsedGb / dev.storageTotalGb).coerceIn(0f, 1f) else 0f
  val ramFrac =
    if (dev.ramTotalGb > 0f) (dev.ramUsedGb / dev.ramTotalGb).coerceIn(0f, 1f) else 0f

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("STORAGE", fontFamily = JetBrainsMonoFontFamily, fontSize = if (interactive) 10.sp else 6.8.sp, color = accent)
        Text(
          "${dev.storageUsedGb.roundToInt()}/${dev.storageTotalGb.roundToInt()} GB",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = if (interactive) 10.sp else 6.8.sp,
          color = JarvisColors.SolarFilament,
        )
      }
      LinearProgressIndicator(
        progress = { storageFrac },
        color = accent,
        trackColor = Color.White.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth().height(if (interactive) 6.dp else 3.dp).clip(CircleShape),
      )
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("RAM", fontFamily = JetBrainsMonoFontFamily, fontSize = if (interactive) 10.sp else 6.8.sp, color = accent)
        Text(
          "${((dev.ramUsedGb * 10f).roundToInt() / 10f)}/${((dev.ramTotalGb * 10f).roundToInt() / 10f)} GB",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = if (interactive) 10.sp else 6.8.sp,
          color = JarvisColors.SolarFilament,
        )
      }
      LinearProgressIndicator(
        progress = { ramFrac },
        color = JarvisColors.AmberWarm,
        trackColor = Color.White.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth().height(if (interactive) 6.dp else 3.dp).clip(CircleShape),
      )
    }

    Text(
      text = "${dev.deviceModel} • ${dev.cpuCores}C • ${dev.displayRefreshHz}Hz",
      fontSize = if (interactive) 11.sp else 6.8.sp,
      color = JarvisColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    if (interactive && callbacks != null) {
      HoloActionPill(
        label = "Refresh Memory & Storage",
        accent = accent,
        onClick = callbacks.onRefreshTelemetry,
      )
    }
  }
}

@Composable
private fun VoiceAssistantTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val statusLabel =
    when {
      state.micListeningActive && state.voiceAmplitude >= 0.08f -> "VOICE DETECTED"
      state.micListeningActive -> "LISTENING LIVE"
      state.micPermissionGranted -> "MIC READY"
      else -> "MIC PERMISSION REQ"
    }

  Column(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.SpaceBetween,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = statusLabel,
        style = glowingTextStyle(accent, if (interactive) 11f else 7.2f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = if (state.micListeningActive) "${(state.voiceAmplitude * 100).roundToInt()}%" else "OFF",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = if (interactive) 10.sp else 7.sp,
        color = JarvisColors.SolarFilament,
      )
    }

    // Real-time 8-band audio waveform driven by AudioRecord
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .height(if (interactive) 68.dp else 28.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(Color.Black.copy(alpha = 0.25f))
          .then(
            if (interactive && callbacks != null) Modifier.clickable { callbacks.onToggleMic() }
            else Modifier
          )
          .padding(horizontal = if (interactive) 12.dp else 6.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(if (interactive) 6.dp else 3.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      state.voiceWaveformBands.forEach { band ->
        val barFrac = if (state.micListeningActive) (0.14f + band * 0.86f).coerceIn(0.14f, 1f) else 0.10f
        Box(
          modifier =
            Modifier.weight(1f)
              .height((if (interactive) 56 else 20).dp * barFrac)
              .clip(CircleShape)
              .background(
                if (state.micListeningActive && band > 0.15f) JarvisColors.SolarFilament
                else accent.copy(alpha = if (state.micListeningActive) 0.72f else 0.28f)
              )
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector =
          if (state.micListeningActive) Icons.Rounded.GraphicEq
          else if (state.micPermissionGranted) Icons.Rounded.Mic
          else Icons.Rounded.MicOff,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(if (interactive) 16.dp else 11.dp),
      )
      Text(
        text =
          if (state.micListeningActive) "${state.voiceDecibels.roundToInt()} dBFS • Real Mic"
          else state.micStatusMessage ?: "Tap Mic orb to analyze voice",
        fontSize = if (interactive) 11.sp else 6.8.sp,
        color = JarvisColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun YouTubeActivityTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val op = state.deviceOperator
  val activeQuery = op.lastYouTubeQuery

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Text(
      text = "YOUTUBE • ${state.previewYouTubeAction.uppercase()}",
      style = glowingTextStyle(accent, if (interactive) 11.5f else 7.4f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text =
        if (activeQuery.isNotBlank()) "Query: \"$activeQuery\""
        else "Real YouTube App Control Ready",
      fontSize = if (interactive) 11.5.sp else 7.2.sp,
      color = JarvisColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = op.lastYouTubeStatus,
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = if (interactive) 10.sp else 6.8.sp,
        color = JarvisColors.SolarFilament,
        maxLines = if (interactive) 2 else 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text =
          if (state.deviceTelemetry.accessibilityEnabled) "Accessibility: Armed for playback/like"
          else "Accessibility: Enable for hands-free control",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = if (interactive) 9.5.sp else 6.4.sp,
        color = JarvisColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (interactive && callbacks != null) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val actions =
          listOf(
            "Search" to Icons.Rounded.Search,
            "Playing" to Icons.Rounded.PlayArrow,
            "Liked" to Icons.Rounded.ThumbUp,
            "Comment" to Icons.AutoMirrored.Rounded.Comment,
          )
        actions.forEach { (label, icon) ->
          val active = state.previewYouTubeAction == label
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (active) accent else Color.Black.copy(alpha = 0.35f),
            border = BorderStroke(0.8.dp, accent.copy(alpha = 0.55f)),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable { callbacks.onSetYouTubeAction(label) },
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
              modifier = Modifier.padding(4.dp),
            ) {
              Icon(
                icon,
                contentDescription = label,
                tint = if (active) JarvisColors.ObsidianBg else accent,
                modifier = Modifier.size(15.dp),
              )
              Text(
                text = label.take(5),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = if (active) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TelegramActivityTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val op = state.deviceOperator
  val targetLabel = op.lastTelegramRecipient.ifBlank { "Device App" }
  val draft = op.draftMessageText
  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Text(
      text = "TELEGRAM • ${targetLabel.uppercase()}",
      style = glowingTextStyle(accent, if (interactive) 11.5f else 7.4f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text =
        if (draft.isNotBlank()) "Draft: \"$draft\""
        else "Status: ${op.lastTelegramStatus}",
      fontSize = if (interactive) 11.5.sp else 7.2.sp,
      color = JarvisColors.TextPrimary,
      maxLines = if (interactive) 2 else 1,
      overflow = TextOverflow.Ellipsis,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(
        Icons.AutoMirrored.Rounded.Send,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(if (interactive) 14.dp else 10.dp),
      )
      Spacer(modifier = Modifier.width(4.dp))
      Text(
        text = if (state.previewTelegramSent) "Share Intent Prepared" else "Confirmation Gate Armed",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = if (interactive) 10.sp else 6.8.sp,
        color = JarvisColors.SolarFilament,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (interactive && callbacks != null) {
      HoloActionPill(
        label = "Open Telegram Operator",
        accent = accent,
        onClick = callbacks.onToggleTelegramSent,
      )
    }
  }
}

@Composable
private fun ActiveTaskMonitorTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
) {
  val smoothProgress by
    animateFloatAsState(
      targetValue = state.activeTaskProgress,
      animationSpec = tween(400),
      label = "taskProg",
    )

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Bottom,
    ) {
      Text(
        text = "${(smoothProgress * 100).toInt()}%",
        style = glowingTextStyle(JarvisColors.SolarFilament, if (interactive) 28f else 17f),
      )
      Text(
        text =
          when {
            state.taskExecution.isRunning -> "EXECUTING"
            state.micListeningActive -> "VOICE LIVE"
            else -> "READY"
          },
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = if (interactive) 10.sp else 6.8.sp,
        color = accent,
      )
    }

    LinearProgressIndicator(
      progress = { smoothProgress },
      color = accent,
      trackColor = Color.White.copy(alpha = 0.12f),
      modifier = Modifier.fillMaxWidth().height(if (interactive) 8.dp else 4.dp).clip(CircleShape),
    )

    Text(
      text = state.taskExecution.currentPhaseLabel.ifBlank { state.activeTaskName },
      fontSize = if (interactive) 12.sp else 7.3.sp,
      color = JarvisColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun AiProcessingTab(
  accent: Color,
  state: ShowroomUiState,
  interactive: Boolean,
  callbacks: PreviewInteractionCallbacks?,
) {
  val stage = state.aiStage
  val stages = AiProcessingStage.entries

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
    Text(
      text = stage.label,
      style = glowingTextStyle(JarvisColors.SolarFilament, if (interactive) 16f else 9.5f),
      maxLines = 1,
    )

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      stages.forEach { s ->
        val active = s == stage
        Box(
          modifier =
            Modifier.weight(1f)
              .height(if (interactive) 8.dp else 4.dp)
              .clip(CircleShape)
              .background(if (active) accent else Color.White.copy(alpha = 0.14f))
        )
      }
    }

    Text(
      text = stage.detail,
      fontSize = if (interactive) 11.5.sp else 7.1.sp,
      color = JarvisColors.TextPrimary,
      maxLines = if (interactive) 2 else 1,
      overflow = TextOverflow.Ellipsis,
    )

    if (interactive && callbacks != null) {
      HoloActionPill(
        label = if (state.micListeningActive) "Stop Voice Sensing" else "Activate Mic Sensing",
        accent = accent,
        onClick = callbacks.onToggleMic,
      )
    }
  }
}

@Composable
private fun HoloActionPill(
  label: String,
  accent: Color,
  onClick: () -> Unit,
) {
  Box(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 48.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(accent.copy(alpha = 0.20f))
        .border(1.dp, accent.copy(alpha = 0.80f), RoundedCornerShape(12.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Rounded.Refresh, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = label,
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        color = JarvisColors.SolarFilament,
      )
    }
  }
}
