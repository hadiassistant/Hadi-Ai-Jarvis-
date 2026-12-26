package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AssistantResponseMode
import com.example.model.DiagnosticHealthStatus
import com.example.model.ShowroomUiState
import com.example.model.VoiceGender
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind
import com.example.model.isValidAuthorizedVoiceId
import com.example.service.PipelineDisplayStage
import com.example.service.VoicePipelineDiagnostics
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily

interface VoiceAliasDiagnosticsCallbacks {
  val onSelectResponseMode: (AssistantResponseMode) -> Unit
  val onAddAlias: (String, VoiceGender?) -> Unit
  val onRemoveAlias: (String) -> Unit
  val onToggleAliasEnabled: (String, Boolean) -> Unit
  val onSetAliasVoiceGender: (String, VoiceGender?) -> Unit
  val onUpdateVoiceProfile: (VoiceProfile) -> Unit
  val onSetVoiceProvider: (VoiceProviderKind, String) -> Unit
  val onTestVoiceIdentity: (VoiceGender) -> Unit
  val onDeleteMemory: (String) -> Unit
  val onClearAllMemories: () -> Unit
  val onRunDiagnostics: () -> Unit
}

@Composable
fun VoiceAliasDiagnosticsSections(
  state: ShowroomUiState,
  callbacks: VoiceAliasDiagnosticsCallbacks,
  onOpenVoiceManager: () -> Unit = {},
) {
  var newAliasText by remember { mutableStateOf("") }
  var newAliasGender by remember { mutableStateOf<VoiceGender?>(null) }
  var proxyUrlDraft by remember(state.voiceSystem.proxyBaseUrl) {
    mutableStateOf(state.voiceSystem.proxyBaseUrl)
  }
  var maleVoiceIdDraft by remember(state.voiceSystem.maleProfile.voiceId) {
    mutableStateOf(state.voiceSystem.maleProfile.voiceId)
  }
  var femaleVoiceIdDraft by remember(state.voiceSystem.femaleProfile.voiceId) {
    mutableStateOf(state.voiceSystem.femaleProfile.voiceId)
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // H. RESPONSE MODES (SMART / VOICE / SILENT) & DYNAMIC ALIASES
    ModuleCard(title = "H. RESPONSE MODES & DYNAMIC ALIASES", icon = Icons.Rounded.RecordVoiceOver) {
      Text("Conversation Response Mode", fontSize = 11.5.sp, color = JarvisColors.TextSecondary)
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AssistantResponseMode.entries.forEach { mode ->
          val selected = state.responseMode == mode
          CompactPill(
            label = mode.bnLabel,
            selected = selected,
            onClick = { callbacks.onSelectResponseMode(mode) },
          )
        }
      }
      Text(
        text = state.responseMode.description,
        fontSize = 11.sp,
        color = JarvisColors.GoldBright,
      )

      Text(
        text = "Primary Wake Name: JARVIS (Permanent — Cannot be disabled)",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 10.5.sp,
        color = Color(0xFF86EFAC),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = newAliasText,
          onValueChange = { newAliasText = it },
          label = { Text("নতুন এলিয়াস নাম (বাংলা/EN)", fontSize = 11.sp) },
          singleLine = true,
          colors = fieldColors(),
          modifier = Modifier.weight(1f).testTag("new_alias_input"),
        )
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = JarvisColors.GoldPrimary,
          modifier =
            Modifier.heightIn(min = 48.dp)
              .clickable {
                if (newAliasText.isNotBlank()) {
                  callbacks.onAddAlias(newAliasText, newAliasGender)
                  newAliasText = ""
                }
              }
              .testTag("add_alias_button"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(Icons.Rounded.Add, contentDescription = "Add alias", tint = JarvisColors.ObsidianBg, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("যোগ", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = JarvisColors.ObsidianBg)
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        CompactPill("Follow Active", newAliasGender == null) { newAliasGender = null }
        CompactPill("Authorized Male", newAliasGender == VoiceGender.MALE) { newAliasGender = VoiceGender.MALE }
        CompactPill("Authorized Female", newAliasGender == VoiceGender.FEMALE) { newAliasGender = VoiceGender.FEMALE }
      }

      if (state.aliases.isEmpty()) {
        Text(
          text = "এখনো কোনো কাস্টম এলিয়াস যোগ করা হয়নি। ভয়েস দিয়ে বলুন বা উপরের ঘরে লিখুন।",
          fontSize = 11.sp,
          color = JarvisColors.TextSecondary,
        )
      } else {
        state.aliases.forEach { alias ->
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF1E170B),
            border = BorderStroke(0.8.dp, if (alias.enabled) JarvisColors.GoldPrimary.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.16f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = alias.name,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (alias.enabled) JarvisColors.SolarFilament else JarvisColors.TextSecondary,
                )
                Text(
                  text =
                    "Voice: ${alias.boundVoiceGender?.label ?: "Active Authorized"} • ${if (alias.enabled) "Active" else "Disabled"}",
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 9.5.sp,
                  color = JarvisColors.TextSecondary,
                )
              }
              Switch(
                checked = alias.enabled,
                onCheckedChange = { callbacks.onToggleAliasEnabled(alias.id, it) },
                colors =
                  SwitchDefaults.colors(
                    checkedThumbColor = JarvisColors.ObsidianBg,
                    checkedTrackColor = JarvisColors.GoldPrimary,
                  ),
              )
              IconButton(
                onClick = { callbacks.onRemoveAlias(alias.id) },
                modifier = Modifier.size(48.dp),
              ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove alias", tint = Color(0xFFFCA5A5))
              }
            }
          }
        }
      }
    }

    // I. STRICT TWO-VOICE-ONLY IDENTITY & SECURE CLONED VOICE PROXY
    ModuleCard(title = "I. AUTHORIZED TWO-VOICE IDENTITY (STRICT)", icon = Icons.Rounded.GraphicEq) {
      val vs = state.voiceSystem
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF2B1B0A),
        border = BorderStroke(0.9.dp, JarvisColors.GoldPrimary.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(Icons.Rounded.Lock, contentDescription = "Locked", tint = JarvisColors.SolarFilament, modifier = Modifier.size(18.dp))
          Text(
            text = "কঠোর নীতি: শুধুমাত্র আপনার দেওয়া দুটি অডিও থেকে তৈরি অনুমোদিত পুরুষ ও নারী Voice ID অনুমোদিত। Android Default TTS, Google TTS বা অন্য কোনো ভয়েসে Fallback স্থায়ীভাবে বন্ধ।",
            fontSize = 10.5.sp,
            color = JarvisColors.SolarFilament,
          )
        }
      }

      Text(
        text = "Status: ${vs.connectionStatus.bnLabel} • Emotion: ${vs.activeEmotion.bnLabel} • Fallback: PERMANENTLY OFF",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 9.5.sp,
        color = JarvisColors.GoldBright,
      )
      if (!vs.lastProviderError.isNullOrBlank()) {
        Text(
          text = vs.lastProviderError,
          fontSize = 11.sp,
          color = Color(0xFFFCA5A5),
        )
      }

      OutlinedTextField(
        value = proxyUrlDraft,
        onValueChange = { proxyUrlDraft = it },
        label = { Text("Secure Voice Proxy URL (https://...)", fontSize = 11.sp) },
        singleLine = true,
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth().testTag("voice_proxy_url_input"),
      )
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = JarvisColors.SurfaceElevated,
        border = BorderStroke(1.dp, JarvisColors.BorderGold),
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { callbacks.onSetVoiceProvider(vs.providerKind, proxyUrlDraft) }
            .testTag("save_proxy_url_button"),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Text("HTTPS ভয়েস প্রক্সি সংরক্ষণ করুন (${vs.providerKind.label})", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.GoldBright)
        }
      }

      Surface(
        shape = RoundedCornerShape(12.dp),
        color = JarvisColors.GoldPrimary,
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onOpenVoiceManager)
            .testTag("section_i_open_voice_manager"),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Text("ভয়েস ম্যানেজার খুলুন (101.mp3 • Upload / Record / Test)", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.ObsidianBg)
        }
      }

      // Authorized Male Profile
      VoiceProfileLockBox(
        title = "Authorized Male Voice (Owner Clip)",
        profile = vs.maleProfile,
        voiceIdValue = maleVoiceIdDraft,
        onVoiceIdChange = { maleVoiceIdDraft = it },
        onSave = {
          callbacks.onUpdateVoiceProfile(
            vs.maleProfile.copy(voiceId = maleVoiceIdDraft.trim())
          )
        },
        onTest = { callbacks.onTestVoiceIdentity(VoiceGender.MALE) },
      )

      // Authorized Female Profile
      VoiceProfileLockBox(
        title = "Authorized Female Voice (Owner Clip)",
        profile = vs.femaleProfile,
        voiceIdValue = femaleVoiceIdDraft,
        onVoiceIdChange = { femaleVoiceIdDraft = it },
        onSave = {
          callbacks.onUpdateVoiceProfile(
            vs.femaleProfile.copy(voiceId = femaleVoiceIdDraft.trim())
          )
        },
        onTest = { callbacks.onTestVoiceIdentity(VoiceGender.FEMALE) },
      )
    }

    // J. USER-APPROVED MEMORY
    ModuleCard(title = "J. USER-APPROVED MEMORY (${state.approvedMemories.size})", icon = Icons.Rounded.Memory) {
      if (state.approvedMemories.isEmpty()) {
        Text(
          text = "ভয়েসে বলুন \"মনে রেখো ...\" — শুধুমাত্র আপনার অনুমোদিত তথ্যই এনক্রিপ্টেড লোকাল মেমোরিতে থাকবে।",
          fontSize = 11.sp,
          color = JarvisColors.TextSecondary,
        )
      } else {
        state.approvedMemories.forEach { mem ->
          Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(mem.value, fontSize = 12.sp, color = JarvisColors.TextPrimary)
              Text(mem.savedAtLabel, fontFamily = JetBrainsMonoFontFamily, fontSize = 9.5.sp, color = JarvisColors.TextSecondary)
            }
            IconButton(
              onClick = { callbacks.onDeleteMemory(mem.id) },
              modifier = Modifier.size(48.dp),
            ) {
              Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete memory", tint = Color(0xFFFCA5A5))
            }
          }
        }
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = Color(0xFF451212),
          modifier =
            Modifier.fillMaxWidth()
              .heightIn(min = 48.dp)
              .clickable(onClick = callbacks.onClearAllMemories),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text("Clear All Approved Memory", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFECACA))
          }
        }
      }
    }

    // K. FULL SELF-DIAGNOSTIC ENGINE (18 CHECKS)
    ModuleCard(title = "K. SELF-DIAGNOSTIC ENGINE", icon = Icons.Rounded.Build) {
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = JarvisColors.GoldPrimary,
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = callbacks.onRunDiagnostics)
            .testTag("run_diagnostics_button"),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
          Icon(Icons.Rounded.VerifiedUser, contentDescription = "Run Diagnostics", tint = JarvisColors.ObsidianBg, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("সম্পূর্ণ সিস্টেম ডায়াগনস্টিক চালান (১৮টি চেক)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = JarvisColors.ObsidianBg)
        }
      }

      val report = state.diagnosticReport
      if (report.items.isNotEmpty()) {
        Text(
          text = "Checked: ${report.checkedAtLabel} • OK: ${report.okCount} • Attention: ${report.issueCount}",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          color = JarvisColors.SolarFilament,
        )
        report.items.forEach { item ->
          val badgeColor =
            when (item.status) {
              DiagnosticHealthStatus.OK -> Color(0xFF86EFAC)
              DiagnosticHealthStatus.WARNING -> JarvisColors.AmberWarm
              DiagnosticHealthStatus.UNCONFIGURED -> Color(0xFF93C5FD)
              DiagnosticHealthStatus.ERROR -> Color(0xFFFCA5A5)
            }
          Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(item.bnTitle, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
              Text(item.status.bnLabel, fontFamily = JetBrainsMonoFontFamily, fontSize = 10.sp, color = badgeColor)
            }
            Text(item.detail, fontSize = 10.5.sp, color = JarvisColors.TextSecondary)
          }
        }
      }
      // Live Expandable Voice-Pipeline Diagnostic Panel (zero secrets exposed)
      VoicePipelineDiagnosticPanel()
    }
  }
}

@Composable
private fun VoicePipelineDiagnosticPanel() {
  var expanded by remember { mutableStateOf(false) }
  val snap by VoicePipelineDiagnostics.snapshot.collectAsStateWithLifecycle()
  val health = snap.captureHealth

  Surface(
    shape = RoundedCornerShape(12.dp),
    color = Color(0xFF1A140A),
    border = BorderStroke(0.9.dp, JarvisColors.GoldPrimary.copy(alpha = 0.6f)),
    modifier = Modifier.fillMaxWidth().testTag("voice_pipeline_diagnostic_panel"),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("voice_pipeline_diagnostic_toggle"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "LIVE VOICE PIPELINE DIAGNOSTICS",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.SolarFilament,
          )
          Text(
            text =
              "State: ${snap.currentStage?.name ?: "IDLE"} • Last OK: ${snap.lastSuccessfulStage?.name ?: "NONE"}",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 9.sp,
            color = JarvisColors.TextSecondary,
          )
        }
        Icon(
          imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
          contentDescription = if (expanded) "Collapse pipeline diagnostics" else "Expand pipeline diagnostics",
          tint = JarvisColors.GoldBright,
        )
      }

      AnimatedVisibility(visible = expanded) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
          verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          // 8-stage pipeline status list
          Text(
            text = "Stage Flow (Live)",
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.GoldBright,
          )
          PipelineDisplayStage.entries.forEach { stage ->
            val stText = snap.stageStatuses[stage] ?: "PENDING"
            val stColor =
              when {
                stText.startsWith("ERROR") || stText.startsWith("FAILED") || stText == "NO_PERMISSION" -> Color(0xFFFCA5A5)
                stText.startsWith("OK") || stText.startsWith("ACTIVE") || stText.startsWith("COMPLETED") || stText.startsWith("PLAYING") -> Color(0xFF86EFAC)
                stText.startsWith("SILENT") || stText.startsWith("SKIPPED") || stText.startsWith("STOPPED") -> JarvisColors.AmberWarm
                else -> JarvisColors.TextSecondary
              }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text(
                text = stage.label,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.TextPrimary,
                modifier = Modifier.width(126.dp),
              )
              Text(
                text = stText,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.5.sp,
                color = stColor,
                modifier = Modifier.weight(1f),
              )
            }
          }

          Spacer(modifier = Modifier.heightIn(min = 4.dp))
          DiagnosticMetricLine("Listening Mode", snap.listeningModeLabel)
          DiagnosticMetricLine(
            "Wake Word Required",
            if (snap.wakeWordRequired) "YES" else "NO",
            valueColor = if (snap.wakeWordRequired) JarvisColors.AmberWarm else Color(0xFF86EFAC),
          )
          DiagnosticMetricLine("App Check", snap.appCheckStatus)
          DiagnosticMetricLine(
            "Audio Capture",
            "${health.audioSourceLabel} • ${health.sampleRateHz}Hz/${health.channelLabel}/${health.formatLabel} • reads=${health.framesRead} (${health.totalSamplesRead}s) zero=${health.zeroLengthReadCount} err=${health.readErrorCount}",
          )
          DiagnosticMetricLine(
            "Audio Levels",
            "rms=${"%.1f".format(health.lastRms)} pk=${health.lastPeakAmplitude} dB=${"%.1f".format(health.lastDb)} thr=${"%.0f".format(health.activeVadThresholdRms)} silence=${health.silenceDurationMs}ms silent=${health.silentInputDetected}",
          )
          DiagnosticMetricLine(
            "Last Utterance",
            "samples=${snap.lastUtteranceSampleCount} (pre=${snap.lastUtterancePreRollSamples}) • wav=${snap.lastWavByteCount}B • rms=${"%.1f".format(snap.lastUtteranceRms)} pk=${snap.lastUtterancePeak}",
          )
          DiagnosticMetricLine("Transcription", snap.lastTranscript.ifBlank { "—" })
          DiagnosticMetricLine(
            "Model Status",
            if (snap.lastModelName.isBlank()) snap.lastModelStatus else "${snap.lastModelName}: ${snap.lastModelStatus}",
          )
          DiagnosticMetricLine("Intent Route", snap.lastRoutingDestination.ifBlank { "—" })
          DiagnosticMetricLine("Last Command", snap.lastCommandAndResult.ifBlank { "—" })
          DiagnosticMetricLine("Aoede Playback", snap.aoedePlaybackStatus)
          DiagnosticMetricLine(
            "Last Error",
            snap.lastError ?: "None",
            valueColor = if (snap.lastError != null) Color(0xFFFCA5A5) else Color(0xFF86EFAC),
          )
          if (snap.recentTraces.isNotEmpty()) {
            Spacer(modifier = Modifier.heightIn(min = 4.dp))
            Text(
              text = "Recent Request Traces (MIC → GEMINI → FN → TTS)",
              fontSize = 10.sp,
              fontWeight = FontWeight.Bold,
              color = JarvisColors.GoldBright,
            )
            snap.recentTraces.takeLast(3).reversed().forEach { trace ->
              val hasErr = trace.errorDetail.isNotBlank()
              DiagnosticMetricLine(
                label = trace.transcript.ifBlank { "(utterance)" }.take(48),
                value = trace.formattedCompact(),
                valueColor = if (hasErr) Color(0xFFFCA5A5) else JarvisColors.TextPrimary,
              )
            }
          }
          Text(
            text = "Security: API keys, App Check tokens, and private credentials are strictly redacted and never shown here.",
            fontSize = 8.5.sp,
            color = JarvisColors.TextSecondary,
          )
        }
      }
    }
  }
}

@Composable
private fun DiagnosticMetricLine(
  label: String,
  value: String,
  valueColor: Color = JarvisColors.TextPrimary,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Text(
      text = label,
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 8.5.sp,
      fontWeight = FontWeight.Bold,
      color = JarvisColors.GoldBright,
    )
    Text(
      text = value,
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 8.5.sp,
      color = valueColor,
    )
  }
}

@Composable
private fun VoiceProfileLockBox(
  title: String,
  profile: VoiceProfile,
  voiceIdValue: String,
  onVoiceIdChange: (String) -> Unit,
  onSave: () -> Unit,
  onTest: () -> Unit,
) {
  val draftValid = isValidAuthorizedVoiceId(voiceIdValue)
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = Color(0xFF1E170B),
    border =
      BorderStroke(
        0.8.dp,
        if (profile.hasRealVoiceId) Color(0xFF86EFAC).copy(alpha = 0.65f) else JarvisColors.AmberWarm.copy(alpha = 0.65f),
      ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = JarvisColors.SolarFilament)
      Text(
        text = "Source: ${profile.authorizedSourceClipName}",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 8.5.sp,
        color = JarvisColors.TextSecondary,
      )
      Text(
        text = "Status: ${profile.enrollmentStatus.bnLabel}",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 9.5.sp,
        color = if (profile.hasRealVoiceId) Color(0xFF86EFAC) else JarvisColors.AmberWarm,
      )
      OutlinedTextField(
        value = voiceIdValue,
        onValueChange = onVoiceIdChange,
        label = { Text("Real Enrolled Voice ID (No placeholder)", fontSize = 10.5.sp) },
        singleLine = true,
        isError = voiceIdValue.isNotBlank() && !draftValid,
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
      )
      if (voiceIdValue.isNotBlank() && !draftValid) {
        Text(
          text = "Placeholder/default ID গ্রহণযোগ্য নয়। ElevenLabs থেকে পাওয়া বাস্তব Voice ID দিন।",
          fontSize = 9.5.sp,
          color = Color(0xFFFCA5A5),
        )
      }
      if (profile.referenceClipAuditNote.isNotBlank()) {
        Text(profile.referenceClipAuditNote, fontSize = 10.sp, color = JarvisColors.AmberWarm)
      }
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = JarvisColors.SurfaceElevated,
          border = BorderStroke(0.8.dp, JarvisColors.BorderGold),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onSave),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text("Lock Voice ID", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.GoldBright)
          }
        }
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = if (profile.hasRealVoiceId) JarvisColors.GoldPrimary else Color(0xFF4B3A1F),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onTest),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text(
              text = if (profile.hasRealVoiceId) "Test Voice" else "Test (Verify)",
              fontSize = 11.5.sp,
              fontWeight = FontWeight.Bold,
              color = if (profile.hasRealVoiceId) JarvisColors.ObsidianBg else JarvisColors.TextSecondary,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ModuleCard(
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
private fun CompactPill(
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
    Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
      Text(
        text = label,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
      )
    }
  }
}

@Composable
private fun fieldColors() =
  OutlinedTextFieldDefaults.colors(
    focusedBorderColor = JarvisColors.GoldBright,
    unfocusedBorderColor = JarvisColors.BorderGold,
    focusedTextColor = JarvisColors.TextPrimary,
    unfocusedTextColor = JarvisColors.TextPrimary,
    focusedLabelColor = JarvisColors.GoldBright,
    unfocusedLabelColor = JarvisColors.TextSecondary,
    cursorColor = JarvisColors.SolarFilament,
  )
