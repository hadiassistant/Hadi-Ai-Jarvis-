package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

@Composable
fun PhoneHealthDashboardScreen(
  state: ShowroomUiState,
  onNavigateMode: (ShowroomViewMode) -> Unit,
  onRefreshTelemetry: () -> Unit,
) {
  BackHandler { onNavigateMode(ShowroomViewMode.SHOWROOM_3D) }

  val dev = state.deviceTelemetry
  val task = state.taskExecution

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
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(
        modifier = Modifier.widthIn(max = 620.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            shape = CircleShape,
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(1.dp, JarvisColors.GoldPrimary),
            modifier = Modifier.heightIn(min = 48.dp).clickable { onNavigateMode(ShowroomViewMode.SHOWROOM_3D) },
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
              border = BorderStroke(1.dp, JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onNavigateMode(ShowroomViewMode.DEVICE_OPERATOR) },
            ) {
              Row(modifier = Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PhoneAndroid, contentDescription = "Phone Operator", tint = JarvisColors.GoldBright, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Phone Ops", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.GoldBright)
              }
            }
            IconButton(
              onClick = onRefreshTelemetry,
              modifier = Modifier.size(48.dp).clip(CircleShape).background(JarvisColors.SurfaceElevated),
            ) {
              Icon(Icons.Rounded.Refresh, contentDescription = "Refresh device telemetry", tint = JarvisColors.GoldBright)
            }
          }
        }

        Text(
          text = "PHONE HEALTH & DIAGNOSTICS",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold,
          letterSpacing = 1.4.sp,
          color = JarvisColors.SolarFilament,
        )

        // 1. BATTERY
        HealthPanelCard(
          title = "BATTERY",
          badge = if (dev.batteryAvailable) "LIVE DEVICE" else "UNAVAILABLE",
          icon = Icons.Rounded.BatteryChargingFull,
        ) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
              text = if (dev.batteryAvailable) "${dev.batteryPercent}%" else "N/A",
              fontSize = 26.sp,
              fontWeight = FontWeight.Bold,
              color = JarvisColors.SolarFilament,
            )
            Text(
              text = if (dev.batteryAvailable) "${dev.batteryTempC}°C • ${dev.batteryHealth}" else "Sensor unavailable",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 11.5.sp,
              color = JarvisColors.GoldBright,
            )
          }
          LinearProgressIndicator(
            progress = { if (dev.batteryAvailable) dev.batteryPercent / 100f else 0f },
            color = JarvisColors.GoldPrimary,
            trackColor = Color.White.copy(alpha = 0.14f),
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
          )
          Text(
            text = "Charging Status: ${dev.batteryChargeSource}",
            fontSize = 12.sp,
            color = JarvisColors.TextSecondary,
          )
        }

        // 2. NETWORK
        HealthPanelCard(
          title = "NETWORK",
          badge = if (state.isEffectivelyOnline) "ONLINE" else "OFFLINE",
          icon = Icons.Rounded.Wifi,
        ) {
          Text(
            text = "${dev.networkType} • ${if (dev.networkConnected) "Internet Connected" else "Offline"}",
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.TextPrimary,
          )
          Text(
            text = "Signal / Validation: ${dev.networkSignalLabel}",
            fontSize = 12.sp,
            color = JarvisColors.TextSecondary,
          )
          Text(
            text =
              if (dev.networkConnected) "Measurable Link Bandwidth: ↓ ${dev.networkDownMbps} Mbps • ↑ ${dev.networkUpMbps} Mbps"
              else "Bandwidth unavailable while offline",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            color = JarvisColors.GoldBright,
          )
        }

        // 3. DEVICE STORAGE, RAM, CPU & DISPLAY
        val storageAvail = (dev.storageTotalGb - dev.storageUsedGb).coerceAtLeast(0f)
        val storageFrac = if (dev.storageTotalGb > 0f) (dev.storageUsedGb / dev.storageTotalGb).coerceIn(0f, 1f) else 0f
        val ramFrac = if (dev.ramTotalGb > 0f) (dev.ramUsedGb / dev.ramTotalGb).coerceIn(0f, 1f) else 0f
        HealthPanelCard(
          title = "DEVICE",
          badge = "LIVE DEVICE",
          icon = Icons.Rounded.Memory,
        ) {
          Text(
            text = "${dev.deviceModel} • ${dev.osVersion}",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.TextPrimary,
          )
          Text(
            text = "CPU: ${dev.cpuInfo} • Display: ${dev.displayRefreshHz} Hz",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            color = JarvisColors.GoldBright,
          )
          if (dev.screenResolution.isNotBlank() || dev.screenBrightnessPercent >= 0) {
            val resPart = dev.screenResolution.ifBlank { "N/A" }
            val dpiPart = if (dev.screenDensityDpi > 0) " (${dev.screenDensityDpi} dpi)" else ""
            val brightPart =
              if (dev.screenBrightnessPercent >= 0) " • Brightness ${dev.screenBrightnessPercent}%"
              else ""
            Text(
              text = "Screen: $resPart$dpiPart$brightPart",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 10.5.sp,
              color = JarvisColors.TextSecondary,
            )
          }
          Text(
            text = "Storage: ${dev.storageUsedGb.roundToInt()} GB used / ${storageAvail.roundToInt()} GB available (${dev.storageTotalGb.roundToInt()} GB total)",
            fontSize = 12.sp,
            color = JarvisColors.TextSecondary,
          )
          LinearProgressIndicator(
            progress = { storageFrac },
            color = JarvisColors.GoldPrimary,
            trackColor = Color.White.copy(alpha = 0.14f),
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
          )
          Text(
            text = "RAM: ${((dev.ramUsedGb * 10f).roundToInt() / 10f)} GB / ${((dev.ramTotalGb * 10f).roundToInt() / 10f)} GB",
            fontSize = 12.sp,
            color = JarvisColors.TextSecondary,
          )
          LinearProgressIndicator(
            progress = { ramFrac },
            color = JarvisColors.AmberWarm,
            trackColor = Color.White.copy(alpha = 0.14f),
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
          )
        }

        // 4. TASK MONITOR
        HealthPanelCard(
          title = "TASK MONITOR",
          badge = if (task.isRunning) "EXECUTING" else "LIVE ENGINE",
          icon = Icons.Rounded.Sync,
        ) {
          Text(
            text = "Current Command: ${task.currentCommand.ifBlank { "None" }}",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.TextPrimary,
          )
          Text(
            text = "Current Action: ${task.currentPhaseLabel}",
            fontSize = 12.sp,
            color = JarvisColors.GoldBright,
          )
          LinearProgressIndicator(
            progress = { task.progressFraction },
            color = JarvisColors.SolarFilament,
            trackColor = Color.White.copy(alpha = 0.14f),
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
          )
          Text(
            text = "Completed (${task.completedActions.size}): ${task.completedActions.takeLast(3).joinToString(" | ").ifBlank { "None yet" }}",
            fontSize = 11.5.sp,
            color = Color(0xFF86EFAC),
          )
          Text(
            text = "Failed (${task.failedActions.size}): ${task.failedActions.takeLast(3).joinToString(" | ").ifBlank { "None" }}",
            fontSize = 11.5.sp,
            color = if (task.failedActions.isEmpty()) JarvisColors.TextMuted else Color(0xFFFCA5A5),
          )
        }

        // 5. ANDROID SANDBOX & TELEMETRY BOUNDARIES (HONEST OS LIMITS)
        HealthPanelCard(
          title = "ANDROID SANDBOX & BOUNDARIES",
          badge = "OS POLICY",
          icon = Icons.Rounded.PhoneAndroid,
        ) {
          Text(
            text = "• Background Mic: Android restricts silent background audio capture when the screen is off. Listening starts on tap or foreground loop.",
            fontSize = 11.5.sp,
            color = JarvisColors.TextSecondary,
          )
          Text(
            text = "• Hardware Clocks & Radio: Unprivileged Android apps cannot read exact per-core GHz frequencies or silently toggle Wi-Fi (opens OS Internet Panel instead).",
            fontSize = 11.5.sp,
            color = JarvisColors.TextSecondary,
          )
          Text(
            text = "• Private Encryption: Personal settings & chat logs are stored locally with Android Keystore AES-256-GCM; no user account or Play Store telemetry is used.",
            fontSize = 11.5.sp,
            color = JarvisColors.GoldBright,
          )
        }
      }
    }
  }
}

@Composable
private fun HealthPanelCard(
  title: String,
  badge: String,
  icon: ImageVector,
  content: @Composable () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(18.dp),
    color = Color(0xFF151008).copy(alpha = 0.90f),
    border = BorderStroke(1.dp, JarvisColors.BorderGold),
    modifier = Modifier.fillMaxWidth().testTag("health_card_${title.lowercase()}"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(icon, contentDescription = null, tint = JarvisColors.GoldBright, modifier = Modifier.size(18.dp))
          Text(
            text = title,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.GoldBright,
          )
        }
        Surface(
          shape = CircleShape,
          color = JarvisColors.GoldPrimary.copy(alpha = 0.2f),
          border = BorderStroke(0.6.dp, JarvisColors.GoldPrimary),
        ) {
          Text(
            text = badge,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.SolarFilament,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
          )
        }
      }
      content()
    }
  }
}
