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
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ShowroomUiState
import com.example.model.VoiceGender
import com.example.model.VoiceLanguagePreference
import com.example.model.VoiceModelStatus
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind
import com.example.model.VoiceSampleQuality
import com.example.model.VoiceSampleStatus
import com.example.model.isValidAuthorizedVoiceId
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

interface VoiceManagerCallbacks {
  val onBack: () -> Unit
  val onDismissBanner: () -> Unit
  val onSaveAndVerifyProvider: (VoiceProviderKind, String, String) -> Unit
  val onSelectGeminiVoice: (VoiceGender, String) -> Unit
  val onPickAudioFile: (VoiceGender) -> Unit
  val onRecordOrStopVoice: (VoiceGender) -> Unit
  val onTogglePreviewSample: (VoiceGender) -> Unit
  val onActivateVoice: (VoiceGender) -> Unit
  val onRemoveVoice: (VoiceGender) -> Unit
  val onSetLanguagePreference: (VoiceGender, VoiceLanguagePreference) -> Unit
  val onLockVoiceModelId: (VoiceProfile) -> Unit
  val onEnrollSampleToProxy: (VoiceGender, Boolean, String) -> Unit
  val onTestVoice: (VoiceGender) -> Unit
}

@Composable
fun VoiceManagerScreen(
  state: ShowroomUiState,
  previewGender: VoiceGender?,
  recordingGender: VoiceGender?,
  recordingElapsedSec: Int,
  recordingAmplitude: Float,
  statusBanner: Pair<Boolean, String>?,
  isBusy: Boolean,
  callbacks: VoiceManagerCallbacks,
) {
  BackHandler { callbacks.onBack() }

  val vs = state.voiceSystem
  var selectedProvider by remember(vs.providerKind) { mutableStateOf(vs.providerKind) }
  var proxyUrlDraft by remember(vs.proxyBaseUrl) { mutableStateOf(vs.proxyBaseUrl) }
  var clientTokenDraft by remember(vs.proxyClientToken) { mutableStateOf(vs.proxyClientToken) }
  var showClientToken by remember { mutableStateOf(false) }

  Box(modifier = Modifier.fillMaxSize()) {
    StarkLabBackdrop(
      orbitYawDeg = 0f,
      orbitPitchDeg = 2f,
      voiceLevel = if (recordingGender != null) recordingAmplitude else state.voiceAmplitude,
      ambientAlpha = 0.95f,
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
        modifier = Modifier.widthIn(max = 660.dp).fillMaxWidth(),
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
                .clickable(onClick = callbacks.onBack)
                .testTag("voice_manager_back"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back to Settings",
                tint = JarvisColors.GoldBright,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                "Settings",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.TextPrimary,
              )
            }
          }

          Surface(
            shape = CircleShape,
            color = Color(0xFF2B1B0A),
            border = BorderStroke(0.9.dp, JarvisColors.GoldPrimary.copy(alpha = 0.75f)),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              Icon(
                Icons.Rounded.Lock,
                contentDescription = "Strict Two-Voice Policy",
                tint = JarvisColors.SolarFilament,
                modifier = Modifier.size(12.dp),
              )
              Text(
                text = "NO FALLBACK • 2-VOICE",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.SolarFilament,
              )
            }
          }
        }

        // Title Card
        Surface(
          shape = RoundedCornerShape(18.dp),
          color = Color(0xFF140E06).copy(alpha = 0.90f),
          border = BorderStroke(1.dp, JarvisColors.GoldPrimary.copy(alpha = 0.7f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = JarvisColors.SolarFilament,
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = "VOICE MANAGER",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
                color = JarvisColors.SolarFilament,
              )
            }
            Text(
              text =
                "মালিকের নিজস্ব পুরুষ (101.mp3) ও ভবিষ্যতের নারী ভয়েস স্যাম্পল, মডেল ID, ভাষা (বাংলা / English) এবং প্রক্সি প্রোভাইডার স্থায়ীভাবে পরিচালনা করুন। Android Default TTS, Google TTS বা কোনো র‍্যান্ডম ভয়েস কখনো ব্যবহার করা হয় না।",
              fontSize = 11.5.sp,
              color = JarvisColors.TextSecondary,
              lineHeight = 16.sp,
            )
            if (isBusy) {
              LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(4.dp)),
                color = JarvisColors.GoldPrimary,
                trackColor = Color.White.copy(alpha = 0.14f),
              )
            }
          }
        }

        // Live Status Banner
        if (statusBanner != null) {
          val (isOk, msg) = statusBanner
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (isOk) Color(0xFF0E2918) else Color(0xFF3A1212),
            border =
              BorderStroke(
                1.dp,
                if (isOk) Color(0xFF4ADE80).copy(alpha = 0.65f) else Color(0xFFF87171).copy(alpha = 0.7f),
              ),
            modifier = Modifier.fillMaxWidth().testTag("voice_manager_status_banner"),
          ) {
            Row(
              modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                if (isOk) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                contentDescription = if (isOk) "Status" else "Alert",
                tint = if (isOk) Color(0xFF86EFAC) else Color(0xFFFCA5A5),
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = msg,
                fontSize = 11.5.sp,
                color = Color.White,
                modifier = Modifier.weight(1f),
              )
              IconButton(
                onClick = callbacks.onDismissBanner,
                modifier = Modifier.size(48.dp),
              ) {
                Icon(
                  Icons.Rounded.Close,
                  contentDescription = "Dismiss message",
                  tint = JarvisColors.TextSecondary,
                  modifier = Modifier.size(16.dp),
                )
              }
            }
          }
        }

        // Voice Provider Configuration Card
        VmSectionCard(title = "VOICE PROVIDER & PROXY", icon = Icons.Rounded.CloudUpload) {
          Text(
            text = "Active Connection: ${vs.connectionStatus.bnLabel}",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            color = JarvisColors.GoldBright,
          )
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            VoiceProviderKind.entries.forEach { kind ->
              val shortLabel =
                when (kind) {
                  VoiceProviderKind.GEMINI_AI_VOICE -> "Gemini AI Voice"
                  VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY -> "Local Free Proxy"
                  VoiceProviderKind.ELEVENLABS_PROXY -> "ElevenLabs Proxy"
                  VoiceProviderKind.GEMINI_LIVE_AUDIO_RESERVED -> "Reserved Future"
                }
              VmPill(
                label = shortLabel,
                selected = selectedProvider == kind,
                testTag = "provider_pill_${kind.providerId}",
                onClick = { selectedProvider = kind },
              )
            }
          }

          Text(
            text = selectedProvider.bnLabel,
            fontSize = 11.sp,
            color = if (selectedProvider.isFreeFirst) Color(0xFF86EFAC) else JarvisColors.GoldBright,
          )

          if (selectedProvider == VoiceProviderKind.GEMINI_AI_VOICE) {
            Text(
              text = "Female AI Voice (স্বয়ংক্রিয় • কোনো আপলোড প্রয়োজন নেই):",
              fontSize = 10.5.sp,
              color = JarvisColors.TextSecondary,
            )
            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              com.example.model.GEMINI_FEMALE_VOICE_OPTIONS.forEach { voiceName ->
                VmPill(
                  label = voiceName,
                  selected = vs.geminiVoiceName == voiceName,
                  testTag = "gemini_female_voice_$voiceName",
                  onClick = { callbacks.onSelectGeminiVoice(VoiceGender.FEMALE, voiceName) },
                )
              }
            }
            Text(
              text = "Male AI Voice (ঐচ্ছিক, কাস্টম 101.mp3 স্লট অক্ষুণ্ণ):",
              fontSize = 10.5.sp,
              color = JarvisColors.TextSecondary,
            )
            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              com.example.model.GEMINI_MALE_VOICE_OPTIONS.forEach { voiceName ->
                VmPill(
                  label = voiceName,
                  selected = vs.geminiMaleVoiceName == voiceName,
                  testTag = "gemini_male_voice_$voiceName",
                  onClick = { callbacks.onSelectGeminiVoice(VoiceGender.MALE, voiceName) },
                )
              }
            }
          } else {
            OutlinedTextField(
              value = proxyUrlDraft,
              onValueChange = { proxyUrlDraft = it },
              label = { Text("HTTPS Voice Proxy URL (https://...)", fontSize = 11.sp) },
              placeholder = { Text("https://your-voice-proxy.example.com", fontSize = 11.sp) },
              singleLine = true,
              colors = vmFieldColors(),
              modifier = Modifier.fillMaxWidth().testTag("vm_proxy_url_input"),
            )

            OutlinedTextField(
              value = clientTokenDraft,
              onValueChange = { clientTokenDraft = it },
              label = { Text("Optional Proxy Client Bearer Token (Encrypted)", fontSize = 11.sp) },
              singleLine = true,
              visualTransformation =
                if (showClientToken) VisualTransformation.None else PasswordVisualTransformation(),
              trailingIcon = {
                IconButton(
                  onClick = { showClientToken = !showClientToken },
                  modifier = Modifier.size(48.dp),
                ) {
                  Icon(
                    if (showClientToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (showClientToken) "Hide token" else "Show token",
                    tint = JarvisColors.TextSecondary,
                  )
                }
              },
              colors = vmFieldColors(),
              modifier = Modifier.fillMaxWidth().testTag("vm_client_token_input"),
            )
          }

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.GoldPrimary,
            modifier =
              Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = !isBusy) {
                  callbacks.onSaveAndVerifyProvider(
                    selectedProvider,
                    proxyUrlDraft,
                    clientTokenDraft,
                  )
                }
                .testTag("vm_save_verify_proxy_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 12.dp),
            ) {
              Icon(
                Icons.Rounded.VerifiedUser,
                contentDescription = "Save and Verify Voice Provider",
                tint = JarvisColors.ObsidianBg,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                if (selectedProvider == VoiceProviderKind.GEMINI_AI_VOICE) "Activate & Verify Gemini AI Voice"
                else "Save & Verify Proxy",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.ObsidianBg,
              )
            }
          }

          if (vs.providerHealthSummary.isNotBlank()) {
            Text(
              text = vs.providerHealthSummary,
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 10.sp,
              color = JarvisColors.SolarFilament,
            )
          }

          Text(
            text =
              if (selectedProvider == VoiceProviderKind.GEMINI_AI_VOICE) {
                "স্বচ্ছ নোট: Firebase AI Logic (gemini-3.1-flash-tts-preview) দিয়ে জেনেরিক নারী AI ভয়েস স্বয়ংক্রিয়ভাবে সক্রিয়। কোনো API key বা স্যাম্পল আপলোড লাগে না—বিদ্যমান Firebase App Check ব্যবহৃত হয়। বাংলা ও ইংরেজিতে একই কণ্ঠ বজায় থাকে; Android Default/System TTS কখনো ব্যবহার হয় না।"
              } else {
                "স্বচ্ছ নোট: কাস্টম নিউরাল ভয়েস ক্লোনের জন্য নিজের কম্পিউটারে/সার্ভারে F5-TTS, XTTS-v2 বা Chatterbox চালিয়ে HTTPS টানেল (Local Free Proxy) দিন অথবা ঐচ্ছিক ElevenLabs Proxy ব্যবহার করুন। কোনো API key এই APK-তে সংরক্ষিত থাকে না।"
              },
            fontSize = 10.5.sp,
            color = JarvisColors.TextSecondary,
            lineHeight = 14.5.sp,
          )
        }

        // A. MALE VOICE PROFILE CARD
        VoiceProfileManagerCard(
          sectionTitle = "A. MALE VOICE",
          profile = vs.maleProfile,
          isSelected = state.voiceGender == VoiceGender.MALE,
          isReadyActive = state.voiceGender == VoiceGender.MALE && vs.isActiveVoiceUsable(VoiceGender.MALE),
          isModelUsable = vs.isActiveVoiceUsable(VoiceGender.MALE),
          isPreviewing = previewGender == VoiceGender.MALE,
          isRecordingThis = recordingGender == VoiceGender.MALE,
          isAnyRecording = recordingGender != null,
          recordingElapsedSec = recordingElapsedSec,
          recordingAmplitude = recordingAmplitude,
          isBusy = isBusy,
          callbacks = callbacks,
        )

        // B. FEMALE VOICE PROFILE CARD
        VoiceProfileManagerCard(
          sectionTitle = "B. FEMALE VOICE",
          profile = vs.femaleProfile,
          isSelected = state.voiceGender == VoiceGender.FEMALE,
          isReadyActive = state.voiceGender == VoiceGender.FEMALE && vs.isActiveVoiceUsable(VoiceGender.FEMALE),
          isModelUsable = vs.isActiveVoiceUsable(VoiceGender.FEMALE),
          isPreviewing = previewGender == VoiceGender.FEMALE,
          isRecordingThis = recordingGender == VoiceGender.FEMALE,
          isAnyRecording = recordingGender != null,
          recordingElapsedSec = recordingElapsedSec,
          recordingAmplitude = recordingAmplitude,
          isBusy = isBusy,
          callbacks = callbacks,
        )

        // Honest Implementation Matrix Footer
        VmSectionCard(title = "HONEST VOICE STATUS SUMMARY", icon = Icons.Rounded.Info) {
          StatusBulletRow(
            label = "101.mp3 অরিজিনাল ও 24 kHz mono প্রস্তুত কপি",
            status = "প্রস্তুত",
            color = Color(0xFF86EFAC),
          )
          StatusBulletRow(
            label = "Voice Manager UI, SAF আপলোড, রেকর্ডার ও AES-256-GCM স্টোরেজ",
            status = "তৈরি",
            color = Color(0xFF86EFAC),
          )
          StatusBulletRow(
            label = "বাংলা ও ইংরেজি অটো-ডিটেকশন (একই লকড ভয়েস)",
            status = "তৈরি",
            color = Color(0xFF86EFAC),
          )
          StatusBulletRow(
            label = "মেল ভয়েস ক্লোনড মডেল (Synthesis Ready)",
            status =
              if (vs.isActiveVoiceUsable(VoiceGender.MALE)) "সক্রিয়"
              else "প্রক্সি ও মডেল বাকি",
            color =
              if (vs.isActiveVoiceUsable(VoiceGender.MALE)) Color(0xFF86EFAC)
              else JarvisColors.AmberWarm,
          )
          StatusBulletRow(
            label = "ফিমেল ভয়েস স্যাম্পল ও মডেল",
            status =
              when {
                vs.isActiveVoiceUsable(VoiceGender.FEMALE) -> "সক্রিয়"
                vs.femaleProfile.hasStoredSample -> "মডেল বাকি"
                else -> "কনফিগার করা হয়নি"
              },
            color =
              when {
                vs.isActiveVoiceUsable(VoiceGender.FEMALE) -> Color(0xFF86EFAC)
                vs.femaleProfile.hasStoredSample -> JarvisColors.AmberWarm
                else -> Color(0xFF93C5FD)
              },
          )
          StatusBulletRow(
            label = "Android / Google / System TTS Fallback",
            status = "স্থায়ীভাবে বন্ধ",
            color = Color(0xFFFCA5A5),
          )
        }
      }
    }
  }
}

@Composable
private fun VoiceProfileManagerCard(
  sectionTitle: String,
  profile: VoiceProfile,
  isSelected: Boolean,
  isReadyActive: Boolean,
  isModelUsable: Boolean,
  isPreviewing: Boolean,
  isRecordingThis: Boolean,
  isAnyRecording: Boolean,
  recordingElapsedSec: Int,
  recordingAmplitude: Float,
  isBusy: Boolean,
  callbacks: VoiceManagerCallbacks,
) {
  val tagPrefix = if (profile.gender == VoiceGender.MALE) "vm_male" else "vm_female"
  var voiceIdDraft by remember(profile.voiceId) { mutableStateOf(profile.voiceId) }
  var showRemoveConfirm by remember { mutableStateOf(false) }
  var showEnrollSection by remember { mutableStateOf(false) }
  var consentChecked by remember { mutableStateOf(false) }
  var authNote by remember { mutableStateOf("") }

  val borderColor =
    when {
      isReadyActive -> Color(0xFF4ADE80).copy(alpha = 0.8f)
      isSelected -> JarvisColors.GoldPrimary
      profile.hasStoredSample -> JarvisColors.AmberWarm.copy(alpha = 0.6f)
      else -> JarvisColors.BorderGold
    }

  val draftValid = isValidAuthorizedVoiceId(voiceIdDraft)

  if (showRemoveConfirm) {
    AlertDialog(
      onDismissRequest = { showRemoveConfirm = false },
      containerColor = Color(0xFF1A140A),
      titleContentColor = JarvisColors.SolarFilament,
      textContentColor = JarvisColors.TextPrimary,
      title = {
        Text(
          "Remove ${if (profile.gender == VoiceGender.MALE) "Male" else "Female"} Voice?",
          fontWeight = FontWeight.Bold,
        )
      },
      text = {
        Text(
          "এই প্রোফাইলের সংরক্ষিত অডিও ফাইল ও লক করা Voice ID মুছে ফেলা হবে। কোনো ডিফল্ট ভয়েস ব্যবহার করা হবে না।",
          fontSize = 13.sp,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showRemoveConfirm = false
            callbacks.onRemoveVoice(profile.gender)
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("${tagPrefix}_confirm_remove"),
        ) {
          Text("Remove", color = Color(0xFFF87171), fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(
          onClick = { showRemoveConfirm = false },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text("Cancel", color = JarvisColors.GoldBright)
        }
      },
    )
  }

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = Color(0xFF151008).copy(alpha = 0.92f),
    border = BorderStroke(1.2.dp, borderColor),
    modifier = Modifier.fillMaxWidth().testTag("${tagPrefix}_card"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      // Card Header + Active/Ready Badge
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            Icons.Rounded.RecordVoiceOver,
            contentDescription = null,
            tint = if (isReadyActive) Color(0xFF86EFAC) else JarvisColors.SolarFilament,
            modifier = Modifier.size(19.dp),
          )
          Text(
            text = sectionTitle,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = JarvisColors.SolarFilament,
          )
        }

        val (badgeBg, badgeFg, badgeText) =
          when {
            isReadyActive -> Triple(Color(0xFF14532D), Color(0xFF86EFAC), "Voice Active • Ready")
            isSelected -> Triple(Color(0xFF4B320B), JarvisColors.GoldBright, "Selected • Pending")
            profile.hasStoredSample -> Triple(Color(0xFF3B2808), JarvisColors.AmberWarm, "Sample Stored")
            else -> Triple(Color(0xFF1E293B), Color(0xFF93C5FD), "Not configured")
          }
        Surface(shape = CircleShape, color = badgeBg) {
          Text(
            text = badgeText,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = badgeFg,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
          )
        }
      }

      Text(
        text = profile.displayName,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Bold,
        color = JarvisColors.TextPrimary,
      )

      // Status Badges (Sample Status, Model Status, Quality)
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        InfoChip(
          label = "Sample: ${profile.sampleStatus.bnLabel}",
          accent =
            when (profile.sampleStatus) {
              VoiceSampleStatus.IMPORTED_VALID -> Color(0xFF86EFAC)
              VoiceSampleStatus.IMPORTED_NEEDS_MORE_DATA -> JarvisColors.AmberWarm
              VoiceSampleStatus.INVALID_SAMPLE,
              VoiceSampleStatus.MISSING_FILE -> Color(0xFFFCA5A5)
              VoiceSampleStatus.NOT_CONFIGURED -> Color(0xFF93C5FD)
            },
        )
        InfoChip(
          label = "Model: ${profile.modelStatus.bnLabel}",
          accent =
            when (profile.modelStatus) {
              VoiceModelStatus.VERIFIED_READY -> Color(0xFF86EFAC)
              VoiceModelStatus.ENROLLED_UNVERIFIED -> JarvisColors.GoldBright
              VoiceModelStatus.SAMPLE_ONLY_NO_MODEL -> JarvisColors.AmberWarm
              VoiceModelStatus.ERROR,
              VoiceModelStatus.PROVIDER_UNAVAILABLE -> Color(0xFFFCA5A5)
              VoiceModelStatus.NOT_CONFIGURED -> Color(0xFF93C5FD)
            },
        )
        if (profile.sampleQuality != VoiceSampleQuality.NONE) {
          InfoChip(
            label = "Quality: ${profile.sampleQuality.bnLabel}",
            accent =
              when (profile.sampleQuality) {
                VoiceSampleQuality.EXCELLENT -> Color(0xFF86EFAC)
                VoiceSampleQuality.USABLE_ZERO_SHOT -> JarvisColors.GoldBright
                VoiceSampleQuality.INSUFFICIENT,
                VoiceSampleQuality.INVALID -> Color(0xFFFCA5A5)
                VoiceSampleQuality.NONE -> JarvisColors.TextSecondary
              },
          )
        }
      }

      // Detailed Audio Metadata Block
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1F180B),
        border = BorderStroke(0.7.dp, JarvisColors.BorderGold.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (profile.authorizedSourceClipName.isNotBlank()) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                Icons.Rounded.AudioFile,
                contentDescription = null,
                tint = JarvisColors.GoldBright,
                modifier = Modifier.size(15.dp),
              )
              Text(
                text = profile.authorizedSourceClipName,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.SolarFilament,
              )
            }
            val sizeText =
              if (profile.sampleSizeBytes >= 1_048_576L) {
                String.format(Locale.ROOT, "%.2f MB", profile.sampleSizeBytes / 1_048_576.0)
              } else {
                String.format(Locale.ROOT, "%.1f KB", profile.sampleSizeBytes / 1024.0)
              }
            val chText = if (profile.sampleChannels == 1) "Mono" else "${profile.sampleChannels}ch"
            Text(
              text =
                "Format: ${profile.sampleFormat.ifBlank { "?" }} • ${String.format(Locale.ROOT, "%.2f", profile.sampleDurationSec)}s • ${profile.sampleRateHz} Hz • $chText • $sizeText",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 9.5.sp,
              color = JarvisColors.TextSecondary,
            )
            if (profile.preparedSamplePath.isNotBlank()) {
              Text(
                text = "Compatible Copy: Ready (24 kHz mono PCM16 WAV • peak-safe)",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.sp,
                color = Color(0xFF86EFAC),
              )
            }
          } else {
            Text(
              text = "No reference audio stored yet. Upload WAV/MP3/M4A or record directly below.",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 9.5.sp,
              color = Color(0xFF93C5FD),
            )
          }

          if (profile.referenceClipAuditNote.isNotBlank()) {
            Text(
              text = profile.referenceClipAuditNote,
              fontSize = 10.5.sp,
              color = JarvisColors.TextSecondary,
              lineHeight = 14.5.sp,
            )
          }

          if (profile.lastTestSummary.isNotBlank()) {
            Text(
              text = "Last Test: ${profile.lastTestSummary}" +
                (if (profile.lastVerifiedAtLabel.isNotBlank()) " (${profile.lastVerifiedAtLabel})" else ""),
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 9.5.sp,
              color = if (profile.modelStatus == VoiceModelStatus.VERIFIED_READY) Color(0xFF86EFAC) else JarvisColors.AmberWarm,
            )
          }
        }
      }

      // Live Recording Meter (only while recording this profile)
      if (isRecordingThis) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = Color(0xFF3A1212),
          border = BorderStroke(1.dp, Color(0xFFF87171)),
          modifier = Modifier.fillMaxWidth().testTag("${tagPrefix}_recording_meter"),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  Icons.Rounded.FiberManualRecord,
                  contentDescription = "Recording active",
                  tint = Color(0xFFF87171),
                  modifier = Modifier.size(14.dp),
                )
                Text(
                  text = String.format(Locale.ROOT, "RECORDING • 00:%02d", recordingElapsedSec),
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 10.5.sp,
                  fontWeight = FontWeight.Bold,
                  color = Color.White,
                )
              }
              Text(
                text = "Tap Stop to Save WAV",
                fontSize = 10.sp,
                color = Color(0xFFFECACA),
              )
            }
            LinearProgressIndicator(
              progress = { recordingAmplitude.coerceIn(0.05f, 1f) },
              modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
              color = Color(0xFFF87171),
              trackColor = Color.White.copy(alpha = 0.16f),
            )
          }
        }
      }

      // Action Buttons Row 1: Upload/Select Audio & Record Voice
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionTileButton(
          label = if (profile.hasStoredSample) "Select File" else "Upload Voice",
          icon = Icons.Rounded.FolderOpen,
          bg = JarvisColors.SurfaceElevated,
          fg = JarvisColors.GoldBright,
          border = JarvisColors.BorderGold,
          enabled = !isBusy && !isAnyRecording,
          testTag = "${tagPrefix}_upload_button",
          modifier = Modifier.weight(1f),
          onClick = { callbacks.onPickAudioFile(profile.gender) },
        )
        ActionTileButton(
          label = if (isRecordingThis) "Stop & Save" else "Record Voice",
          icon = if (isRecordingThis) Icons.Rounded.Stop else Icons.Rounded.Mic,
          bg = if (isRecordingThis) Color(0xFF991B1B) else JarvisColors.SurfaceElevated,
          fg = if (isRecordingThis) Color.White else JarvisColors.SolarFilament,
          border = if (isRecordingThis) Color(0xFFF87171) else JarvisColors.BorderGold,
          enabled = !isBusy && (!isAnyRecording || isRecordingThis),
          testTag = "${tagPrefix}_record_button",
          modifier = Modifier.weight(1f),
          onClick = { callbacks.onRecordOrStopVoice(profile.gender) },
        )
      }

      // Action Buttons Row 2: Sample Preview & Real Test Voice
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionTileButton(
          label = if (isPreviewing) "Stop Preview" else "Preview Sample",
          icon = if (isPreviewing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
          bg = JarvisColors.SurfaceElevated,
          fg = if (profile.hasStoredSample) JarvisColors.TextPrimary else JarvisColors.TextMuted,
          border = JarvisColors.BorderGold,
          enabled = profile.hasStoredSample && !isAnyRecording,
          testTag = "${tagPrefix}_preview_button",
          modifier = Modifier.weight(1f),
          onClick = { callbacks.onTogglePreviewSample(profile.gender) },
        )
        ActionTileButton(
          label = if (isModelUsable) "Test Voice" else "Test (Verify)",
          icon = Icons.Rounded.GraphicEq,
          bg = if (isModelUsable) JarvisColors.GoldPrimary else Color(0xFF3E2F16),
          fg = if (isModelUsable) JarvisColors.ObsidianBg else JarvisColors.TextSecondary,
          border = if (isModelUsable) JarvisColors.SolarFilament else JarvisColors.BorderGold,
          enabled = !isBusy && !isAnyRecording,
          testTag = "${tagPrefix}_test_button",
          modifier = Modifier.weight(1f),
          onClick = { callbacks.onTestVoice(profile.gender) },
        )
      }

      // Action Buttons Row 3: Activate, Replace, Remove
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionTileButton(
          label = if (isSelected) "Selected" else "Activate",
          icon = Icons.Rounded.CheckCircle,
          bg = if (isSelected) Color(0xFF1E3A1F) else JarvisColors.SurfaceElevated,
          fg = if (isSelected) Color(0xFF86EFAC) else JarvisColors.GoldBright,
          border = if (isSelected) Color(0xFF4ADE80) else JarvisColors.BorderGold,
          enabled = !isBusy,
          testTag = "${tagPrefix}_activate_button",
          modifier = Modifier.weight(1f),
          onClick = { callbacks.onActivateVoice(profile.gender) },
        )
        ActionTileButton(
          label = "Replace",
          icon = Icons.Rounded.SwapHoriz,
          bg = JarvisColors.SurfaceElevated,
          fg = JarvisColors.TextPrimary,
          border = JarvisColors.BorderGold,
          enabled = !isBusy && !isAnyRecording,
          testTag = "${tagPrefix}_replace_button",
          modifier = Modifier.weight(1f),
          onClick = { callbacks.onPickAudioFile(profile.gender) },
        )
        ActionTileButton(
          label = "Remove",
          icon = Icons.Rounded.DeleteOutline,
          bg = Color(0xFF3A1212),
          fg = Color(0xFFFCA5A5),
          border = Color(0xFFF87171).copy(alpha = 0.6f),
          enabled = !isBusy && !isAnyRecording && (profile.hasStoredSample || profile.voiceId.isNotBlank()),
          testTag = "${tagPrefix}_remove_button",
          modifier = Modifier.weight(1f),
          onClick = { showRemoveConfirm = true },
        )
      }

      // Language Settings
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            Icons.Rounded.Translate,
            contentDescription = null,
            tint = JarvisColors.GoldBright,
            modifier = Modifier.size(15.dp),
          )
          Text(
            text = "Language Settings (Same Locked Voice)",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.TextPrimary,
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          VoiceLanguagePreference.entries.forEach { pref ->
            VmPill(
              label = pref.bnLabel,
              selected = profile.languagePreference == pref,
              testTag = "${tagPrefix}_lang_${pref.name.lowercase()}",
              onClick = { callbacks.onSetLanguagePreference(profile.gender, pref) },
            )
          }
        }
      }

      // Voice Model ID Input + Lock Button
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = voiceIdDraft,
          onValueChange = { voiceIdDraft = it },
          label = { Text("Real Enrolled Voice Model ID", fontSize = 10.5.sp) },
          singleLine = true,
          isError = voiceIdDraft.isNotBlank() && !draftValid,
          colors = vmFieldColors(),
          modifier = Modifier.weight(1f).testTag("${tagPrefix}_voice_id_input"),
        )
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = JarvisColors.SurfaceElevated,
          border = BorderStroke(1.dp, JarvisColors.GoldPrimary),
          modifier =
            Modifier.heightIn(min = 48.dp)
              .clickable(enabled = !isBusy) {
                callbacks.onLockVoiceModelId(
                  profile.copy(voiceId = voiceIdDraft.trim())
                )
              }
              .testTag("${tagPrefix}_lock_id_button"),
        ) {
          Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              "Lock ID",
              fontSize = 11.5.sp,
              fontWeight = FontWeight.Bold,
              color = JarvisColors.GoldBright,
            )
          }
        }
      }
      if (voiceIdDraft.isNotBlank() && !draftValid) {
        Text(
          text = "Placeholder/default/Google/system ID গ্রহণযোগ্য নয়।",
          fontSize = 9.5.sp,
          color = Color(0xFFFCA5A5),
        )
      }

      // Expandable Enroll Sample via Proxy Panel
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1C160A),
        border = BorderStroke(0.7.dp, JarvisColors.BorderGold),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { showEnrollSection = !showEnrollSection }
                .testTag("${tagPrefix}_toggle_enroll"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Enroll Sample via Connected Proxy",
              fontSize = 11.5.sp,
              fontWeight = FontWeight.Bold,
              color = JarvisColors.GoldBright,
            )
            Icon(
              if (showEnrollSection) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
              contentDescription = if (showEnrollSection) "Collapse" else "Expand",
              tint = JarvisColors.GoldBright,
            )
          }
          if (showEnrollSection) {
            Column(
              modifier = Modifier.padding(bottom = 8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { consentChecked = !consentChecked },
              ) {
                Checkbox(
                  checked = consentChecked,
                  onCheckedChange = { consentChecked = it },
                  colors =
                    CheckboxDefaults.colors(
                      checkedColor = JarvisColors.GoldPrimary,
                      checkmarkColor = JarvisColors.ObsidianBg,
                      uncheckedColor = JarvisColors.BorderGold,
                    ),
                )
                Text(
                  text = "আমি নিশ্চিত করছি এটি আমার নিজের অথবা লিখিত অনুমতিপ্রাপ্ত কণ্ঠস্বর।",
                  fontSize = 11.sp,
                  color = JarvisColors.TextPrimary,
                  modifier = Modifier.weight(1f),
                )
              }
              OutlinedTextField(
                value = authNote,
                onValueChange = { authNote = it },
                label = { Text("Authorization Note (min 10 chars)", fontSize = 10.5.sp) },
                placeholder = { Text("Owner's own recorded Bengali voice", fontSize = 10.5.sp) },
                singleLine = true,
                colors = vmFieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("${tagPrefix}_auth_note_input"),
              )
              Surface(
                shape = RoundedCornerShape(10.dp),
                color =
                  if (profile.hasStoredSample && consentChecked && authNote.trim().length >= 10)
                    JarvisColors.GoldPrimary
                  else Color(0xFF3E2F16),
                modifier =
                  Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = !isBusy && profile.hasStoredSample) {
                      callbacks.onEnrollSampleToProxy(
                        profile.gender,
                        consentChecked,
                        authNote.trim(),
                      )
                    }
                    .testTag("${tagPrefix}_enroll_button"),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Text(
                    "Enroll Sample to Voice Proxy",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color =
                      if (profile.hasStoredSample && consentChecked && authNote.trim().length >= 10)
                        JarvisColors.ObsidianBg
                      else JarvisColors.TextSecondary,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun VmSectionCard(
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
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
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
private fun ActionTileButton(
  label: String,
  icon: ImageVector,
  bg: Color,
  fg: Color,
  border: Color,
  enabled: Boolean,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = if (enabled) bg else bg.copy(alpha = 0.45f),
    border = BorderStroke(0.9.dp, if (enabled) border else border.copy(alpha = 0.35f)),
    modifier =
      modifier.heightIn(min = 48.dp)
        .clickable(enabled = enabled, onClick = onClick)
        .testTag(testTag),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Icon(
        icon,
        contentDescription = label,
        tint = if (enabled) fg else fg.copy(alpha = 0.5f),
        modifier = Modifier.size(15.dp),
      )
      Spacer(modifier = Modifier.width(4.dp))
      Text(
        text = label,
        fontSize = 10.8.sp,
        fontWeight = FontWeight.Bold,
        color = if (enabled) fg else fg.copy(alpha = 0.5f),
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun VmPill(
  label: String,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  Surface(
    shape = CircleShape,
    color = if (selected) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
    border = BorderStroke(0.9.dp, if (selected) JarvisColors.SolarFilament else JarvisColors.BorderGold),
    modifier = Modifier.heightIn(min = 48.dp).clickable(onClick = onClick).testTag(testTag),
  ) {
    Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
      Text(
        text = label,
        fontSize = 10.8.sp,
        fontWeight = FontWeight.Bold,
        color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
      )
    }
  }
}

@Composable
private fun InfoChip(
  label: String,
  accent: Color,
) {
  Surface(
    shape = CircleShape,
    color = accent.copy(alpha = 0.14f),
    border = BorderStroke(0.7.dp, accent.copy(alpha = 0.5f)),
  ) {
    Text(
      text = label,
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 9.sp,
      fontWeight = FontWeight.Bold,
      color = accent,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

@Composable
private fun StatusBulletRow(
  label: String,
  status: String,
  color: Color,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      fontSize = 11.sp,
      color = JarvisColors.TextPrimary,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    Text(
      text = status,
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 9.5.sp,
      fontWeight = FontWeight.Bold,
      color = color,
    )
  }
}

@Composable
private fun vmFieldColors() =
  OutlinedTextFieldDefaults.colors(
    focusedBorderColor = JarvisColors.GoldBright,
    unfocusedBorderColor = JarvisColors.BorderGold,
    focusedTextColor = JarvisColors.TextPrimary,
    unfocusedTextColor = JarvisColors.TextPrimary,
    focusedLabelColor = JarvisColors.GoldBright,
    unfocusedLabelColor = JarvisColors.TextSecondary,
    cursorColor = JarvisColors.SolarFilament,
    errorBorderColor = Color(0xFFF87171),
    errorLabelColor = Color(0xFFFCA5A5),
  )
