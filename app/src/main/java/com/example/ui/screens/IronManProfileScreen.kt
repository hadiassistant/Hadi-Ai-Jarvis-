package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AssistantPersonalityMode
import com.example.model.CoreProfileSettings
import com.example.model.DesignStyleVariant
import com.example.model.LabThemePreset
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.model.SpeechLanguageMode
import com.example.model.VoiceGender
import com.example.service.JarvisForegroundService
import com.example.ui.components.CenterJarvisReferenceOrb
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.components.VoiceAliasDiagnosticsCallbacks
import com.example.ui.components.VoiceAliasDiagnosticsSections
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

/**
 * Full-screen Iron Man Helmet Personal Profile & Settings Center.
 * Live updates Core Appearance, Background Customization, Voice Calibration,
 * Assistant Personality, Permissions/Security, Offline/Online General Settings,
 * Dynamic Aliases, Locked Male/Female Voice Identity, Memory, and Self-Diagnostics.
 */
@Composable
fun IronManProfileScreen(
  state: ShowroomUiState,
  onReturnToShowroom: () -> Unit,
  onNavigateMode: (ShowroomViewMode) -> Unit,
  onUpdateProfile: (CoreProfileSettings) -> Unit,
  onSelectVoiceGender: (VoiceGender) -> Unit,
  onSelectLanguageMode: (SpeechLanguageMode) -> Unit,
  onToggleTts: (Boolean) -> Unit,
  onSelectGlobalVariant: (DesignStyleVariant) -> Unit,
  onClearHistory: () -> Unit,
  onResetDefaults: () -> Unit,
  onRequestMicPermission: () -> Unit,
  onRequestContactsPermission: () -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenNotificationListenerSettings: () -> Unit,
  onToggleBackgroundService: (Boolean) -> Unit,
  onToggleContinuousCommandMode: (Boolean) -> Unit = {},
  onSelectListeningMode: (com.example.service.ListeningOperatingMode) -> Unit = {},
  onWakeWordThresholdChange: (Float) -> Unit = {},
  onOpenSetupWizard: () -> Unit,
  onOpenVoiceManager: () -> Unit = {},
  voiceAliasCallbacks: VoiceAliasDiagnosticsCallbacks? = null,
) {
  BackHandler { onReturnToShowroom() }

  val profile = state.profileSettings
  val dev = state.deviceTelemetry

  Box(modifier = Modifier.fillMaxSize()) {
    StarkLabBackdrop(
      orbitYawDeg = 0f,
      orbitPitchDeg = 4f,
      voiceLevel = state.voiceAmplitude,
      ambientAlpha = 1f,
      profile = profile,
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
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
                .clickable(onClick = onReturnToShowroom)
                .testTag("profile_back_showroom"),
          ) {
            Row(modifier = Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Core", tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("3D Core", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }

          Surface(
            shape = CircleShape,
            color = if (state.isEffectivelyOnline) Color(0xFF14532D) else Color(0xFF7F1D1D),
          ) {
            Text(
              text =
                if (profile.forceOfflineMode) "OFFLINE MODE"
                else if (state.isEffectivelyOnline) "ONLINE (${dev.networkType})"
                else "OFFLINE (NO LINK)",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 9.5.sp,
              fontWeight = FontWeight.Bold,
              color = Color.White,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
          }
        }

        // Live Core Preview Card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = Color(0xFF140E06).copy(alpha = 0.85f),
          border = BorderStroke(1.dp, JarvisColors.GoldPrimary.copy(alpha = 0.65f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            CenterJarvisReferenceOrb(
              orbSize = 78.dp,
              orbitYawDeg = 0f,
              isHighlighted = false,
              isMicActive = state.micListeningActive,
              voiceLevel = state.voiceAmplitude,
              revealProgress = 1f,
              profile = profile,
              onClick = { },
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                text = "MARK HUD • PERSONAL PROFILE",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.SolarFilament,
              )
              Text(
                text = "Live customization for the Golden Core, Stark Lab ambiance, voice persona, AI behavior, and Android permissions.",
                fontSize = 12.sp,
                color = JarvisColors.TextSecondary,
              )
            }
          }
        }

        // Quick Mode Launchers
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          QuickModeTile("AI Chat", Icons.Rounded.ChatBubbleOutline, Modifier.weight(1f)) {
            onNavigateMode(ShowroomViewMode.AI_CHAT)
          }
          QuickModeTile("Phone Ops", Icons.Rounded.PhoneAndroid, Modifier.weight(1f)) {
            onNavigateMode(ShowroomViewMode.DEVICE_OPERATOR)
          }
          QuickModeTile("Health", Icons.Rounded.MonitorHeart, Modifier.weight(1f)) {
            onNavigateMode(ShowroomViewMode.HEALTH_DASHBOARD)
          }
        }

        // A. CORE APPEARANCE
        ProfileSectionCard(title = "A. CORE APPEARANCE", icon = Icons.Rounded.AutoAwesome) {
          SliderControlRow(
            label = "Core Brightness",
            value = profile.coreBrightness,
            range = 0.4f..1.8f,
            displayValue = "${(profile.coreBrightness * 100).roundToInt()}%",
            onValueChange = { onUpdateProfile(profile.copy(coreBrightness = it)) },
          )
          SliderControlRow(
            label = "Glow Intensity",
            value = profile.coreGlowIntensity,
            range = 0.2f..1.8f,
            displayValue = "${(profile.coreGlowIntensity * 100).roundToInt()}%",
            onValueChange = { onUpdateProfile(profile.copy(coreGlowIntensity = it)) },
          )
          SliderControlRow(
            label = "Rotation Speed",
            value = profile.coreRotationSpeed,
            range = 0.2f..2.5f,
            displayValue = "${(profile.coreRotationSpeed * 10f).roundToInt() / 10f}x",
            onValueChange = { onUpdateProfile(profile.copy(coreRotationSpeed = it)) },
          )
          SliderControlRow(
            label = "Energy Effects",
            value = profile.coreEnergyEffects,
            range = 0f..1.6f,
            displayValue = "${(profile.coreEnergyEffects * 100).roundToInt()}%",
            onValueChange = { onUpdateProfile(profile.copy(coreEnergyEffects = it)) },
          )
        }

        // B. BACKGROUND CUSTOMIZATION
        ProfileSectionCard(title = "B. BACKGROUND CUSTOMIZATION", icon = Icons.Rounded.Palette) {
          Text("Futuristic Lab Theme", fontSize = 12.sp, color = JarvisColors.TextSecondary)
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            LabThemePreset.entries.forEach { preset ->
              val selected = profile.labTheme == preset
              SelectablePill(
                label = preset.label,
                selected = selected,
                onClick = { onUpdateProfile(profile.copy(labTheme = preset)) },
              )
            }
          }
          SliderControlRow(
            label = "Background Brightness",
            value = profile.bgBrightness,
            range = 0.4f..1.6f,
            displayValue = "${(profile.bgBrightness * 100).roundToInt()}%",
            onValueChange = { onUpdateProfile(profile.copy(bgBrightness = it)) },
          )
          SliderControlRow(
            label = "Chamber Lighting Intensity",
            value = profile.bgIntensity,
            range = 0.2f..1.6f,
            displayValue = "${(profile.bgIntensity * 100).roundToInt()}%",
            onValueChange = { onUpdateProfile(profile.copy(bgIntensity = it)) },
          )
          SliderControlRow(
            label = "Backdrop Darkness",
            value = profile.bgDarkness,
            range = 0f..0.85f,
            displayValue = "${(profile.bgDarkness * 100).roundToInt()}%",
            onValueChange = { onUpdateProfile(profile.copy(bgDarkness = it)) },
          )
        }

        // C. VOICE SETTINGS
        ProfileSectionCard(title = "C. VOICE SETTINGS", icon = Icons.Rounded.RecordVoiceOver) {
          ToggleControlRow(
            label = "Authorized JARVIS Voice Output (Strict 2-Voice)",
            checked = state.ttsEnabled,
            onCheckedChange = onToggleTts,
          )
          Text("Voice Persona & Recognition Language", fontSize = 12.sp, color = JarvisColors.TextSecondary)
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            VoiceGender.entries.forEach { gender ->
              SelectablePill(
                label = "${gender.label} Voice",
                selected = state.voiceGender == gender,
                onClick = { onSelectVoiceGender(gender) },
              )
            }
            SpeechLanguageMode.entries.forEach { lang ->
              SelectablePill(
                label = lang.label,
                selected = state.speechLanguageMode == lang,
                onClick = { onSelectLanguageMode(lang) },
              )
            }
          }
          SliderControlRow(
            label = "Voice Speed",
            value = profile.voiceSpeed,
            range = 0.6f..1.6f,
            displayValue = "${(profile.voiceSpeed * 10f).roundToInt() / 10f}x",
            onValueChange = { onUpdateProfile(profile.copy(voiceSpeed = it)) },
          )
          SliderControlRow(
            label = "Voice Volume",
            value = profile.voiceVolume,
            range = 0.1f..1.0f,
            displayValue = "${(profile.voiceVolume * 100).roundToInt()}%",
            onValueChange = { onUpdateProfile(profile.copy(voiceVolume = it)) },
          )
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.GoldPrimary,
            modifier =
              Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onOpenVoiceManager)
                .testTag("open_voice_manager_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 12.dp),
            ) {
              Icon(
                Icons.Rounded.RecordVoiceOver,
                contentDescription = "Open Voice Manager",
                tint = JarvisColors.ObsidianBg,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                "Open Voice Manager (Male & Female)",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.ObsidianBg,
              )
            }
          }
        }

        // D. ASSISTANT PERSONALITY
        ProfileSectionCard(title = "D. ASSISTANT PERSONALITY", icon = Icons.Rounded.Psychology) {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            AssistantPersonalityMode.entries.forEach { mode ->
              SelectablePill(
                label = mode.label,
                selected = profile.personalityMode == mode,
                onClick = { onUpdateProfile(profile.copy(personalityMode = mode)) },
              )
            }
          }
          Text(
            text = profile.personalityMode.promptDirective,
            fontSize = 12.sp,
            color = JarvisColors.GoldBright,
          )
        }

        // E. SECURITY & PERMISSIONS
        ProfileSectionCard(title = "E. SECURITY & ANDROID PERMISSIONS", icon = Icons.Rounded.Security) {
          PermissionActionRow(
            title = "Microphone (Voice Commands)",
            granted = state.micPermissionGranted,
            actionLabel = if (state.micPermissionGranted) "Active" else "Grant",
            onClick = onRequestMicPermission,
          )
          PermissionActionRow(
            title = "Contacts (SMS Contact Lookup)",
            granted = dev.contactsPermissionGranted,
            actionLabel = if (dev.contactsPermissionGranted) "Active" else "Grant",
            onClick = onRequestContactsPermission,
          )
          PermissionActionRow(
            title = "Accessibility (Global Back / Home / Shade)",
            granted = dev.accessibilityEnabled,
            actionLabel = if (dev.accessibilityEnabled) "Enabled" else "Enable",
            onClick = onOpenAccessibilitySettings,
          )
          PermissionActionRow(
            title = "Notification Listener (Live Alerts / SMS)",
            granted = dev.notificationListenerEnabled,
            actionLabel = if (dev.notificationListenerEnabled) "Enabled" else "Enable",
            onClick = onOpenNotificationListenerSettings,
          )

          ToggleControlRow(
            label = "Confirm Before Sending Messages",
            checked = profile.confirmBeforeSend,
            onCheckedChange = { onUpdateProfile(profile.copy(confirmBeforeSend = it)) },
          )
          ToggleControlRow(
            label = "Confirm Before Deleting Files",
            checked = profile.confirmBeforeDelete,
            onCheckedChange = { onUpdateProfile(profile.copy(confirmBeforeDelete = it)) },
          )
          ToggleControlRow(
            label = "Confirm Security & Payment Actions",
            checked = profile.confirmBeforeSecurityOrPay,
            onCheckedChange = { onUpdateProfile(profile.copy(confirmBeforeSecurityOrPay = it)) },
          )
          ToggleControlRow(
            label = "Save Conversation History",
            checked = profile.saveConversationHistory,
            onCheckedChange = { onUpdateProfile(profile.copy(saveConversationHistory = it)) },
          )

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF451212),
            border = BorderStroke(1.dp, Color(0xFFF87171).copy(alpha = 0.6f)),
            modifier =
              Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onClearHistory)
                .testTag("clear_history_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 12.dp),
            ) {
              Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear History", tint = Color(0xFFFECACA), modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Clear Saved Conversation History (${state.chatMessages.size})",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFECACA),
              )
            }
          }
        }

        // F. GENERAL SETTINGS
        ProfileSectionCard(title = "F. GENERAL & NETWORK MODES", icon = Icons.Rounded.Tune) {
          ToggleControlRow(
            label = "Force Offline Mode (Local Commands Only)",
            checked = profile.forceOfflineMode,
            onCheckedChange = { onUpdateProfile(profile.copy(forceOfflineMode = it)) },
          )
          ToggleControlRow(
            label = "Live Internet Search Integration",
            checked = profile.onlineSearchEnabled,
            onCheckedChange = { onUpdateProfile(profile.copy(onlineSearchEnabled = it)) },
          )
          ToggleControlRow(
            label = "High-Detail Lightning & Beam Effects",
            checked = profile.highPerformanceAnimations,
            onCheckedChange = { onUpdateProfile(profile.copy(highPerformanceAnimations = it)) },
          )
          Text("Holographic Card Theme", fontSize = 12.sp, color = JarvisColors.TextSecondary)
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            DesignStyleVariant.entries.forEach { variant ->
              SelectablePill(
                label = variant.label,
                selected = state.activeVariant == variant,
                onClick = { onSelectGlobalVariant(variant) },
              )
            }
          }

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(1.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onResetDefaults)
                .testTag("reset_profile_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 12.dp),
            ) {
              Icon(Icons.Rounded.Restore, contentDescription = "Reset Profile", tint = JarvisColors.GoldBright, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Reset Profile Customization to Defaults", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = JarvisColors.GoldBright)
            }
          }
        }

        // G. PRIVATE EDITION PRIVACY, CLOUD AI & BACKGROUND SERVICE
        ProfileSectionCard(title = "G. PRIVATE EDITION PRIVACY & SERVICE", icon = Icons.Rounded.Security) {
          Text(
            text = "Encrypted Local Storage: Active (Android Keystore AES-256-GCM) • Single-Owner APK (No Accounts)",
            fontSize = 11.5.sp,
            color = Color(0xFF86EFAC),
          )
          ToggleControlRow(
            label = "Allow External Cloud AI (Gemini)",
            checked = profile.allowExternalGeminiAi,
            onCheckedChange = { onUpdateProfile(profile.copy(allowExternalGeminiAi = it)) },
          )
          ToggleControlRow(
            label = "Share Device Telemetry with Cloud AI",
            checked = profile.shareTelemetryWithAi,
            onCheckedChange = { onUpdateProfile(profile.copy(shareTelemetryWithAi = it)) },
          )
          val liveListenState by JarvisForegroundService.listeningState.collectAsStateWithLifecycle()
          val liveMicHardware by JarvisForegroundService.liveMicActive.collectAsStateWithLifecycle()
          val liveFgsError by JarvisForegroundService.lastError.collectAsStateWithLifecycle()
          val liveWakeNote by JarvisForegroundService.lastWakeNote.collectAsStateWithLifecycle()
          val liveWakeCount by JarvisForegroundService.wakeEventsCount.collectAsStateWithLifecycle()

          Text("Listening Operating Mode (4 Modes)", fontSize = 12.sp, color = JarvisColors.TextSecondary)
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            com.example.service.ListeningOperatingMode.entries.forEach { mode ->
              SelectablePill(
                label = mode.bnLabel,
                selected = profile.listeningMode == mode,
                onClick = { onSelectListeningMode(mode) },
              )
            }
          }
          Text(
            text = profile.listeningMode.bnDescription,
            fontSize = 11.sp,
            color = JarvisColors.GoldBright,
          )
          SliderControlRow(
            label = "Wake Word Confidence Threshold",
            value = profile.wakeWordConfidenceThreshold,
            range = 0.30f..0.90f,
            displayValue = "${(profile.wakeWordConfidenceThreshold * 100).roundToInt()}%",
            onValueChange = onWakeWordThresholdChange,
          )
          ToggleControlRow(
            label = "Microphone & Background Listening (One-Tap • ${state.micUiState.label})",
            checked = profile.backgroundServiceEnabled,
            onCheckedChange = onToggleBackgroundService,
          )
          Text(
            text =
              "বাস্তব অবস্থা: ${state.micUiState.label} (${state.micUiState.bnLabel}) • হার্ডওয়্যার মাইক: ${if (state.isMicHardwareLive) "চালু" else "বন্ধ"} • Wake Count: $liveWakeCount" +
                (if (!state.micStatusReason.isNullOrBlank()) "\nকারণ: ${state.micStatusReason}" else "") +
                (if (!liveWakeNote.isNullOrBlank()) "\n$liveWakeNote" else "") +
                (if (!liveFgsError.isNullOrBlank()) "\n$liveFgsError" else ""),
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            color =
              when (state.micUiState) {
                com.example.service.MicrophoneUiState.LISTENING -> Color(0xFF86EFAC)
                com.example.service.MicrophoneUiState.RECONNECTING -> Color(0xFFFBBF24)
                else -> JarvisColors.GoldBright
              },
          )
          ToggleControlRow(
            label = "Continuous Command Mode (No Repeated Wake Word)",
            checked = profile.continuousCommandMode,
            onCheckedChange = onToggleContinuousCommandMode,
          )
          ToggleControlRow(
            label = "Resume Listening After Device Boot (Android 14+ Tap)",
            checked = profile.startOnBootEnabled,
            onCheckedChange = { onUpdateProfile(profile.copy(startOnBootEnabled = it)) },
          )
          Text(
            text = "একবার মাইক্রোফোন চালু করলে স্থায়ী নোটিফিকেশন সহ (FOREGROUND_SERVICE_MICROPHONE) ব্যাকগ্রাউন্ড ও স্ক্রিন বন্ধ অবস্থাতেও লোকাল VAD-এর মাধ্যমে লিসেনিং চালু থাকে। এটি শুধুমাত্র MICROPHONE OFF, নোটিফিকেশনের STOP, অথবা ভয়েস কমান্ড ('JARVIS microphone off' / 'মাইক্রোফোন বন্ধ করো') দিলে বন্ধ হয়। Force Stop, OEM ব্যাটারি কিল, কল বা Android 14+ রিবুটের পর পুনরায় ট্যাপ প্রয়োজন হতে পারে।",
            fontSize = 10.5.sp,
            color = JarvisColors.TextSecondary,
          )

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.GoldPrimary,
            modifier =
              Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onOpenSetupWizard)
                .testTag("open_setup_wizard_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 12.dp),
            ) {
              Icon(Icons.Rounded.Security, contentDescription = "Setup Wizard", tint = JarvisColors.ObsidianBg, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("১২-ধাপের বাংলা পার্সোনাল সেটআপ উইজার্ড", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = JarvisColors.ObsidianBg)
            }
          }
        }

        if (voiceAliasCallbacks != null) {
          VoiceAliasDiagnosticsSections(
            state = state,
            callbacks = voiceAliasCallbacks,
            onOpenVoiceManager = onOpenVoiceManager,
          )
        }
      }
    }
  }
}

@Composable
private fun QuickModeTile(
  label: String,
  icon: ImageVector,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = JarvisColors.SurfaceElevated,
    border = BorderStroke(1.dp, JarvisColors.BorderGold),
    modifier = modifier.heightIn(min = 52.dp).clickable(onClick = onClick),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
      modifier = Modifier.padding(horizontal = 8.dp),
    ) {
      Icon(icon, contentDescription = label, tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
      Spacer(modifier = Modifier.width(5.dp))
      Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
    }
  }
}

@Composable
private fun ProfileSectionCard(
  title: String,
  icon: ImageVector,
  content: @Composable () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(18.dp),
    color = Color(0xFF151008).copy(alpha = 0.90f),
    border = BorderStroke(1.dp, JarvisColors.BorderGold),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = JarvisColors.SolarFilament, modifier = Modifier.size(18.dp))
        Text(
          text = title,
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 11.5.sp,
          fontWeight = FontWeight.Bold,
          letterSpacing = 1.sp,
          color = JarvisColors.SolarFilament,
        )
      }
      content()
    }
  }
}

@Composable
private fun SliderControlRow(
  label: String,
  value: Float,
  range: ClosedFloatingPointRange<Float>,
  displayValue: String,
  onValueChange: (Float) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(label, fontSize = 12.sp, color = JarvisColors.TextPrimary)
      Text(displayValue, fontFamily = JetBrainsMonoFontFamily, fontSize = 11.5.sp, color = JarvisColors.GoldBright)
    }
    Slider(
      value = value.coerceIn(range.start, range.endInclusive),
      onValueChange = onValueChange,
      valueRange = range,
      colors =
        SliderDefaults.colors(
          thumbColor = JarvisColors.SolarFilament,
          activeTrackColor = JarvisColors.GoldPrimary,
          inactiveTrackColor = Color.White.copy(alpha = 0.16f),
        ),
    )
  }
}

@Composable
private fun ToggleControlRow(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      fontSize = 12.5.sp,
      color = JarvisColors.TextPrimary,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = JarvisColors.ObsidianBg,
          checkedTrackColor = JarvisColors.GoldPrimary,
          uncheckedThumbColor = JarvisColors.TextSecondary,
          uncheckedTrackColor = JarvisColors.SurfaceElevated,
        ),
    )
  }
}

@Composable
private fun SelectablePill(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    shape = CircleShape,
    color = if (selected) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
    border = BorderStroke(0.9.dp, if (selected) JarvisColors.SolarFilament else JarvisColors.BorderGold),
    modifier = Modifier.heightIn(min = 48.dp).clickable(onClick = onClick),
  ) {
    Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
      Text(
        text = label,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Bold,
        color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
      )
    }
  }
}

@Composable
private fun PermissionActionRow(
  title: String,
  granted: Boolean,
  actionLabel: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
      Text(title, fontSize = 12.5.sp, color = JarvisColors.TextPrimary)
      Text(
        text = if (granted) "Authorized" else "Not enabled",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 10.sp,
        color = if (granted) Color(0xFF86EFAC) else JarvisColors.AmberWarm,
      )
    }
    Surface(
      shape = CircleShape,
      color = if (granted) Color(0xFF14532D) else JarvisColors.GoldPrimary,
      modifier = Modifier.heightIn(min = 48.dp).clickable(onClick = onClick),
    ) {
      Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(
          text = actionLabel,
          fontSize = 11.5.sp,
          fontWeight = FontWeight.Bold,
          color = if (granted) Color.White else JarvisColors.ObsidianBg,
        )
      }
    }
  }
}
