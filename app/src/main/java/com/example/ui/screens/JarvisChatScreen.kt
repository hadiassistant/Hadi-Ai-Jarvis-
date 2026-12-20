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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ChatMessageRole
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.model.SpeechLanguageMode
import com.example.model.VoiceGender
import com.example.ui.components.LiveExecutionStepBanner
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun JarvisChatScreen(
  state: ShowroomUiState,
  onNavigateMode: (ShowroomViewMode) -> Unit,
  onSubmitCommand: (String) -> Unit,
  onClickMic: () -> Unit,
  onToggleTts: (Boolean) -> Unit,
  onSelectVoiceGender: (VoiceGender) -> Unit,
  onSelectLanguageMode: (SpeechLanguageMode) -> Unit,
) {
  BackHandler { onNavigateMode(ShowroomViewMode.SHOWROOM_3D) }

  var inputText by remember { mutableStateOf("") }
  val listState = rememberLazyListState()
  val uriHandler = LocalUriHandler.current

  LaunchedEffect(state.chatMessages.size) {
    if (state.chatMessages.isNotEmpty()) {
      listState.animateScrollToItem(state.chatMessages.size - 1)
    }
  }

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
        modifier = Modifier.widthIn(max = 620.dp).fillMaxSize(),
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
                .testTag("chat_back_showroom"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "3D Core", tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(5.dp))
              Text("3D Core", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }

          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(
              shape = CircleShape,
              color = if (state.isEffectivelyOnline) Color(0xFF14532D) else Color(0xFF7F1D1D),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onNavigateMode(ShowroomViewMode.IRON_MAN_PROFILE) },
            ) {
              Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                Text(
                  text = if (state.isEffectivelyOnline) "ONLINE" else "OFFLINE",
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 9.5.sp,
                  fontWeight = FontWeight.Bold,
                  color = Color.White,
                )
              }
            }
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
              onClick = { onToggleTts(!state.ttsEnabled) },
              modifier =
                Modifier.size(48.dp)
                  .clip(CircleShape)
                  .background(JarvisColors.SurfaceElevated),
            ) {
              Icon(
                imageVector = if (state.ttsEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                contentDescription = "Toggle Spoken Responses",
                tint = JarvisColors.GoldBright,
              )
            }
          }
        }

        // Voice Gender & Speech Language Bar
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          VoiceGender.entries.forEach { g ->
            val selected = state.voiceGender == g
            Surface(
              shape = CircleShape,
              color = if (selected) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
              border = BorderStroke(0.8.dp, JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onSelectVoiceGender(g) },
            ) {
              Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(
                  text = g.label,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
                )
              }
            }
          }
          SpeechLanguageMode.entries.forEach { lang ->
            val selected = state.speechLanguageMode == lang
            Surface(
              shape = CircleShape,
              color = if (selected) JarvisColors.AmberWarm else JarvisColors.SurfaceElevated,
              border = BorderStroke(0.8.dp, JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onSelectLanguageMode(lang) },
            ) {
              Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(
                  text = lang.label,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
                )
              }
            }
          }
          Surface(
            shape = CircleShape,
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(0.8.dp, JarvisColors.GoldPrimary.copy(alpha = 0.6f)),
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
              Text(
                text = "${state.responseMode.bnLabel} • ${state.voiceSystem.activeEmotion.bnLabel}",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.SolarFilament,
              )
            }
          }
        }

        if (state.taskExecution.isRunning || state.taskExecution.steps.isNotEmpty()) {
          LiveExecutionStepBanner(execution = state.taskExecution, modifier = Modifier.fillMaxWidth())
        }

        // Conversation History
        LazyColumn(
          state = listState,
          modifier = Modifier.weight(1f).fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (state.chatMessages.isEmpty()) {
            item {
              Surface(
                shape = RoundedCornerShape(16.dp),
                color = JarvisColors.SurfaceElevated.copy(alpha = 0.8f),
                border = BorderStroke(1.dp, JarvisColors.BorderGold),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  Text(
                    text = "জার্ভিস বাংলা ভয়েস ও কথোপকথন মোড সক্রিয়",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = JarvisColors.SolarFilament,
                  )
                  Text(
                    text = "স্বাভাবিকভাবে বাংলায় বলুন বা লিখুন — যেমন: \"জার্ভিস, টেলিগ্রাম খোলো\", \"আমার ব্যাটারি কত আছে?\", \"ইউটিউব খুলে দাও\", অথবা \"আমার সঙ্গে কথা বলো\"।",
                    fontSize = 13.sp,
                    color = JarvisColors.TextSecondary,
                  )
                }
              }
            }
          }

          items(state.chatMessages, key = { it.id }) { msg ->
            val isUser = msg.role == ChatMessageRole.USER
            Box(
              modifier = Modifier.fillMaxWidth(),
              contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
              Surface(
                shape = RoundedCornerShape(16.dp),
                color =
                  when {
                    msg.isError -> Color(0xFF3B1313)
                    isUser -> JarvisColors.GoldPrimary.copy(alpha = 0.22f)
                    else -> Color(0xFF17120A).copy(alpha = 0.92f)
                  },
                border =
                  BorderStroke(
                    0.9.dp,
                    when {
                      msg.isError -> Color(0xFFF87171)
                      isUser -> JarvisColors.GoldBright
                      else -> JarvisColors.BorderGold
                    },
                  ),
                modifier = Modifier.widthIn(max = 460.dp),
              ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      text = if (isUser) "YOU" else "J.A.R.V.I.S",
                      fontFamily = JetBrainsMonoFontFamily,
                      fontSize = 9.5.sp,
                      fontWeight = FontWeight.Bold,
                      color = if (isUser) JarvisColors.SolarFilament else JarvisColors.GoldBright,
                    )
                    if (msg.timestampLabel.isNotBlank()) {
                      Text(
                        text = msg.timestampLabel,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.sp,
                        color = JarvisColors.TextMuted,
                      )
                    }
                  }

                  Text(
                    text = msg.text,
                    fontSize = 13.5.sp,
                    color = if (msg.isError) Color(0xFFFECACA) else JarvisColors.TextPrimary,
                  )

                  if (msg.planSteps.isNotEmpty()) {
                    Column(
                      modifier =
                        Modifier.fillMaxWidth()
                          .clip(RoundedCornerShape(10.dp))
                          .background(Color.Black.copy(alpha = 0.35f))
                          .padding(8.dp),
                      verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                      Text(
                        text = "ACTION PLAN",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = JarvisColors.GoldPrimary,
                      )
                      msg.planSteps.forEachIndexed { idx, step ->
                        Text("${idx + 1}. $step", fontSize = 11.sp, color = JarvisColors.TextSecondary)
                      }
                    }
                  }

                  if (msg.sources.isNotEmpty()) {
                    Column(
                      modifier =
                        Modifier.fillMaxWidth()
                          .clip(RoundedCornerShape(10.dp))
                          .background(Color(0xFF0E141D).copy(alpha = 0.85f))
                          .padding(8.dp),
                      verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                      Text(
                        text = "WEB SOURCES",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = JarvisColors.SolarFilament,
                      )
                      msg.sources.forEach { src ->
                        Column(
                          modifier =
                            Modifier.fillMaxWidth()
                              .heightIn(min = 48.dp)
                              .clip(RoundedCornerShape(8.dp))
                              .background(Color.White.copy(alpha = 0.05f))
                              .clickable {
                                runCatching { uriHandler.openUri(src.url) }
                              }
                              .padding(8.dp),
                          verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                          Text(
                            text = "${src.title} (${src.domain})",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = JarvisColors.GoldBright,
                          )
                          Text(
                            text = src.snippet,
                            fontSize = 10.5.sp,
                            color = JarvisColors.TextSecondary,
                            maxLines = 2,
                          )
                        }
                      }
                    }
                  }
                }
              }
            }
          }

          if (state.aiLoading) {
            item {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(6.dp),
              ) {
                CircularProgressIndicator(
                  color = JarvisColors.SolarFilament,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = state.aiStage.detail,
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 11.sp,
                  color = JarvisColors.GoldBright,
                )
              }
            }
          }
        }

        // Quick Bengali-First Command Suggestions
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          listOf(
            "জার্ভিস, টেলিগ্রাম খোলো।",
            "জার্ভিস, ইউটিউব খুলে দাও।",
            "জার্ভিস, আমার ব্যাটারি কত আছে?",
            "জার্ভিস, ফোনের স্টোরেজ দেখাও।",
            "জার্ভিস, আমার নোটিফিকেশনগুলো পড়ো।",
            "জার্ভিস, ওয়াইফাই চালু করো।",
            "জার্ভিস, হোম স্ক্রিনে ফিরে যাও।",
            "জার্ভিস, আমার সঙ্গে কথা বলো।",
          ).forEach { prompt ->
            Surface(
              shape = CircleShape,
              color = JarvisColors.SurfaceElevated,
              border = BorderStroke(0.8.dp, JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onSubmitCommand(prompt) },
            ) {
              Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(prompt, fontSize = 11.sp, color = JarvisColors.TextPrimary)
              }
            }
          }
        }

        // Input Composer + Mic
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedTextField(
            value =
              if (state.micListeningActive && state.partialTranscript.isNotBlank()) state.partialTranscript
              else inputText,
            onValueChange = { inputText = it },
            placeholder = {
              Text(
                text =
                  when (state.micUiState) {
                    com.example.service.MicrophoneUiState.MICROPHONE_OFF ->
                      "বাংলায় বলুন বা লিখুন (যেমন: জার্ভিস, টেলিগ্রাম খোলো)..."
                    else -> "${state.micUiState.label} • ${state.micUiState.bnLabel}"
                  },
                fontSize = 12.5.sp,
              )
            },
            singleLine = true,
            colors =
              OutlinedTextFieldDefaults.colors(
                focusedBorderColor = JarvisColors.GoldBright,
                unfocusedBorderColor = JarvisColors.BorderGold,
                focusedTextColor = JarvisColors.TextPrimary,
                unfocusedTextColor = JarvisColors.TextPrimary,
              ),
            modifier = Modifier.weight(1f).testTag("chat_command_input"),
          )

          IconButton(
            onClick = {
              val trimmed = inputText.trim()
              if (trimmed.isNotEmpty()) {
                inputText = ""
                onSubmitCommand(trimmed)
              }
            },
            modifier =
              Modifier.size(48.dp)
                .clip(CircleShape)
                .background(JarvisColors.GoldPrimary)
                .testTag("chat_send_button"),
          ) {
            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send command", tint = JarvisColors.ObsidianBg)
          }

          val micOn = state.micUiState != com.example.service.MicrophoneUiState.MICROPHONE_OFF
          IconButton(
            onClick = onClickMic,
            modifier =
              Modifier.size(48.dp)
                .clip(CircleShape)
                .background(if (micOn) JarvisColors.SolarFilament else JarvisColors.SurfaceElevated)
                .testTag("chat_mic_button"),
          ) {
            Icon(
              Icons.Rounded.Mic,
              contentDescription = "Microphone: ${state.micUiState.label}",
              tint = if (micOn) JarvisColors.ObsidianBg else JarvisColors.GoldBright,
            )
          }
        }
      }
    }
  }
}
