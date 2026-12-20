package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.DesignStyleVariant
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

/**
 * Large Golden 3D Microphone button placed slightly above the lower navigation area,
 * keeping its exact size and position while reporting its exact center for the
 * Microphone-to-Core golden electrical beam.
 */
@Composable
fun GoldenCoreMicButton(
  isListening: Boolean,
  voiceLevel: Float,
  waveformBands: List<Float>,
  revealProgress: Float,
  onClick: () -> Unit,
  onMicCenterPositioned: (Offset) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val infinite = rememberInfiniteTransition(label = "goldenMic3D")
  val ringSpin by
    infinite.animateFloat(
      initialValue = 0f,
      targetValue = 360f,
      animationSpec = infiniteRepeatable(tween(if (isListening) 2400 else 6500, easing = LinearEasing)),
      label = "ringSpin",
    )
  val pulse by
    infinite.animateFloat(
      initialValue = 0.96f,
      targetValue = if (isListening) 1.07f else 1.02f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(if (isListening) 820 else 1800, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "micPulse",
    )

  val smoothVoice = voiceLevel.coerceIn(0f, 1f)

  Box(
    modifier =
      modifier
        .size(96.dp)
        .graphicsLayer {
          alpha = revealProgress.coerceIn(0f, 1f)
          val s = 0.45f + 0.55f * revealProgress.coerceIn(0f, 1f)
          scaleX = s
          scaleY = s
          translationY = (1f - revealProgress) * 34.dp.toPx()
        }
        .onGloballyPositioned { coords ->
          val pos = coords.positionInRoot()
          onMicCenterPositioned(
            Offset(
              pos.x + coords.size.width / 2f,
              pos.y + coords.size.height / 2f,
            )
          )
        },
    contentAlignment = Alignment.Center,
  ) {
    // Bright golden outer ring + voice-reactive outer glow & energy pulses
    Canvas(modifier = Modifier.fillMaxSize()) {
      val cx = size.width / 2f
      val cy = size.height / 2f
      val ringR = (size.minDimension * 0.44f) * pulse * (1f + smoothVoice * 0.08f)

      drawCircle(
        brush =
          Brush.radialGradient(
            listOf(
              JarvisColors.SolarFilament.copy(
                alpha = if (isListening) (0.28f + smoothVoice * 0.42f) else 0.14f
              ),
              JarvisColors.GoldPrimary.copy(
                alpha = if (isListening) (0.34f + smoothVoice * 0.36f) else 0.18f
              ),
              JarvisColors.AmberWarm.copy(alpha = 0.08f),
              Color.Transparent,
            ),
            center = Offset(cx, cy),
            radius = size.minDimension * (0.52f + smoothVoice * 0.08f),
          ),
        radius = size.minDimension * (0.52f + smoothVoice * 0.08f),
        center = Offset(cx, cy),
      )

      rotate(degrees = ringSpin + smoothVoice * 45f, pivot = Offset(cx, cy)) {
        val arcs = listOf(0f to 82f, 100f to 62f, 180f to 82f, 280f to 60f)
        arcs.forEach { (start, sweep) ->
          drawArc(
            brush =
              Brush.sweepGradient(
                listOf(JarvisColors.AmberWarm, JarvisColors.SolarFilament, JarvisColors.GoldBright)
              ),
            startAngle = start,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(cx - ringR, cy - ringR),
            size = Size(ringR * 2f, ringR * 2f),
            style = Stroke(width = (2.6f + smoothVoice * 1.4f).dp.toPx(), cap = StrokeCap.Round),
          )
        }
      }

      drawCircle(
        color = JarvisColors.SolarFilament.copy(alpha = 0.65f + smoothVoice * 0.35f),
        radius = ringR * 0.87f,
        center = Offset(cx, cy),
        style = Stroke(width = 1.2.dp.toPx()),
      )
    }

    // 3D Sculpted Metallic-Gold Sphere Microphone Button
    Box(
      modifier =
        Modifier.size(66.dp)
          .clip(CircleShape)
          .background(
            Brush.radialGradient(
              colors =
                if (isListening) {
                  listOf(
                    JarvisColors.SolarFilament,
                    JarvisColors.GoldBright,
                    JarvisColors.GoldPrimary,
                    JarvisColors.AmberDeep,
                  )
                } else {
                  listOf(
                    Color(0xFF4A3715),
                    Color(0xFF281C0A),
                    Color(0xFF0E0B05),
                  )
                },
              center = Offset(24f, 18f),
            )
          )
          .border(
            width = if (isListening) 2.dp else 1.5.dp,
            brush =
              Brush.linearGradient(
                listOf(JarvisColors.SolarFilament, JarvisColors.GoldBright, JarvisColors.AmberDeep)
              ),
            shape = CircleShape,
          )
          .clickable(onClick = onClick)
          .testTag("golden_mic_button"),
      contentAlignment = Alignment.Center,
    ) {
      if (isListening) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        ) {
          waveformBands.forEachIndexed { idx, band ->
            val centerBias = if (idx in 2..5) 1.15f else 0.85f
            val hDp = (6f + (band * 24f * centerBias)).coerceIn(6f, 30f)
            Box(
              modifier =
                Modifier.width(3.dp)
                  .height(hDp.dp)
                  .clip(CircleShape)
                  .background(JarvisColors.ObsidianBg.copy(alpha = 0.88f))
            )
          }
        }
      } else {
        Icon(
          imageVector = Icons.Rounded.Mic,
          contentDescription = "JARVIS Voice Microphone",
          tint = JarvisColors.GoldBright,
          modifier = Modifier.size(30.dp),
        )
      }
    }
  }
}

/**
 * Tilted 3D Iron Man Helmet Profile & Settings button placed on the right side of the lower interface.
 */
@Composable
fun TiltedHelmetHomeButton(
  revealProgress: Float,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .size(60.dp)
        .graphicsLayer {
          alpha = revealProgress.coerceIn(0f, 1f)
          val s = 0.45f + 0.55f * revealProgress.coerceIn(0f, 1f)
          scaleX = s
          scaleY = s
          rotationY = -16f
          rotationX = 8f
          rotationZ = 6f
          cameraDistance = 12f * density
        }
        .clip(CircleShape)
        .background(
          Brush.radialGradient(
            listOf(
              JarvisColors.GoldPrimary.copy(alpha = 0.22f),
              Color(0xFF1A1207).copy(alpha = 0.72f),
              Color.Transparent,
            )
          )
        )
        .border(
          width = 1.1.dp,
          brush =
            Brush.linearGradient(
              listOf(JarvisColors.GoldBright.copy(alpha = 0.85f), JarvisColors.AmberDeep.copy(alpha = 0.35f))
            ),
          shape = CircleShape,
        )
        .clickable(onClick = onClick)
        .testTag("helmet_home_button"),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(modifier = Modifier.size(34.dp)) {
      val w = size.width
      val h = size.height

      val outerHelmet =
        Path().apply {
          moveTo(w * 0.26f, h * 0.08f)
          lineTo(w * 0.74f, h * 0.08f)
          lineTo(w * 0.88f, h * 0.36f)
          lineTo(w * 0.82f, h * 0.76f)
          lineTo(w * 0.62f, h * 0.94f)
          lineTo(w * 0.38f, h * 0.94f)
          lineTo(w * 0.18f, h * 0.76f)
          lineTo(w * 0.12f, h * 0.36f)
          close()
        }

      drawPath(
        path = outerHelmet,
        brush =
          Brush.linearGradient(
            listOf(
              Color(0xFF7A1C12).copy(alpha = 0.88f),
              Color(0xFF3E1809).copy(alpha = 0.92f),
            )
          ),
      )
      drawPath(
        path = outerHelmet,
        brush = Brush.linearGradient(listOf(JarvisColors.SolarFilament, JarvisColors.AmberWarm)),
        style = Stroke(width = 1.8.dp.toPx(), join = StrokeJoin.Round),
      )

      val faceplate =
        Path().apply {
          moveTo(w * 0.30f, h * 0.22f)
          lineTo(w * 0.43f, h * 0.32f)
          lineTo(w * 0.57f, h * 0.32f)
          lineTo(w * 0.70f, h * 0.22f)
          lineTo(w * 0.73f, h * 0.64f)
          lineTo(w * 0.59f, h * 0.84f)
          lineTo(w * 0.41f, h * 0.84f)
          lineTo(w * 0.27f, h * 0.64f)
          close()
        }
      drawPath(
        path = faceplate,
        brush =
          Brush.verticalGradient(
            listOf(JarvisColors.GoldBright, JarvisColors.GoldPrimary, JarvisColors.AmberDeep)
          ),
      )
      drawPath(
        path = faceplate,
        color = JarvisColors.SolarFilament.copy(alpha = 0.85f),
        style = Stroke(width = 1.dp.toPx(), join = StrokeJoin.Round),
      )

      drawLine(
        color = Color.White,
        start = Offset(w * 0.31f, h * 0.46f),
        end = Offset(w * 0.45f, h * 0.50f),
        strokeWidth = 2.6.dp.toPx(),
        cap = StrokeCap.Round,
      )
      drawLine(
        color = Color.White,
        start = Offset(w * 0.69f, h * 0.46f),
        end = Offset(w * 0.55f, h * 0.50f),
        strokeWidth = 2.6.dp.toPx(),
        cap = StrokeCap.Round,
      )
      drawLine(
        color = JarvisColors.ObsidianBg.copy(alpha = 0.85f),
        start = Offset(w * 0.41f, h * 0.72f),
        end = Offset(w * 0.59f, h * 0.72f),
        strokeWidth = 1.4.dp.toPx(),
        cap = StrokeCap.Round,
      )
    }
  }
}

/**
 * Small futuristic golden holographic Eye icon in the upper-right corner.
 * Clicking expands/collapses the sleek HUD Vision & Quick-Launch Controls.
 */
@Composable
fun FuturisticEyeHudButton(
  expanded: Boolean,
  revealProgress: Float,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val infinite = rememberInfiniteTransition(label = "holoEye")
  val scanSpin by
    infinite.animateFloat(
      initialValue = 0f,
      targetValue = 360f,
      animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing)),
      label = "eyeScan",
    )

  Box(
    modifier =
      modifier
        .size(48.dp)
        .graphicsLayer {
          alpha = revealProgress.coerceIn(0f, 1f)
          val s = 0.45f + 0.55f * revealProgress.coerceIn(0f, 1f)
          scaleX = s
          scaleY = s
        }
        .clip(CircleShape)
        .background(
          if (expanded) JarvisColors.GoldPrimary.copy(alpha = 0.24f)
          else Color(0xFF140F07).copy(alpha = 0.58f)
        )
        .border(
          width = if (expanded) 1.3.dp else 0.9.dp,
          color = if (expanded) JarvisColors.SolarFilament else JarvisColors.GoldPrimary.copy(alpha = 0.7f),
          shape = CircleShape,
        )
        .clickable(onClick = onClick)
        .testTag("eye_hud_button"),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(modifier = Modifier.size(28.dp)) {
      val w = size.width
      val h = size.height
      val cx = w / 2f
      val cy = h / 2f

      val eyeOutline =
        Path().apply {
          moveTo(w * 0.08f, cy)
          quadraticTo(cx, h * 0.14f, w * 0.92f, cy)
          quadraticTo(cx, h * 0.86f, w * 0.08f, cy)
          close()
        }
      drawPath(
        path = eyeOutline,
        color = JarvisColors.GoldBright,
        style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round),
      )

      rotate(degrees = scanSpin, pivot = Offset(cx, cy)) {
        drawArc(
          color = JarvisColors.SolarFilament,
          startAngle = 0f,
          sweepAngle = 110f,
          useCenter = false,
          topLeft = Offset(cx - w * 0.18f, cy - w * 0.18f),
          size = Size(w * 0.36f, w * 0.36f),
          style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
        )
        drawArc(
          color = JarvisColors.AmberWarm,
          startAngle = 180f,
          sweepAngle = 110f,
          useCenter = false,
          topLeft = Offset(cx - w * 0.18f, cy - w * 0.18f),
          size = Size(w * 0.36f, w * 0.36f),
          style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
        )
      }

      drawCircle(
        color = JarvisColors.SolarFilament,
        radius = w * 0.075f,
        center = Offset(cx, cy),
      )
    }
  }
}

/**
 * Collapsible holographic HUD menu toggled by the upper-right Eye button.
 * Houses Chat, Virtual Phone, Phone Health, Online/Offline status, Orbit Speed,
 * Auto-Orbit, Zoom, Compare Mode, Style Variants, and Intro Replay cleanly out of sight
 * until opened.
 */
@Composable
fun EyeVisionControlPanel(
  visible: Boolean,
  state: ShowroomUiState,
  onNavigateMode: (ShowroomViewMode) -> Unit,
  onToggleAutoOrbit: () -> Unit,
  onAdjustSpeed: (Float) -> Unit,
  onZoomChange: (Float) -> Unit,
  onResetCamera: () -> Unit,
  onOpenCompare: () -> Unit,
  onSelectGlobalVariant: (DesignStyleVariant) -> Unit,
  onReplayStartup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  AnimatedVisibility(
    visible = visible,
    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.92f, animationSpec = tween(220)),
    exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.94f, animationSpec = tween(160)),
    modifier = modifier,
  ) {
    Surface(
      shape = RoundedCornerShape(18.dp),
      color = Color(0xFF100C06).copy(alpha = 0.92f),
      border = BorderStroke(1.dp, JarvisColors.GoldPrimary.copy(alpha = 0.65f)),
      modifier = Modifier.width(284.dp),
    ) {
      Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "OPTICAL HUD",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            color = JarvisColors.GoldBright,
          )
          Surface(
            shape = CircleShape,
            color = if (state.isEffectivelyOnline) Color(0xFF14532D) else Color(0xFF7F1D1D),
          ) {
            Text(
              text =
                if (state.profileSettings.forceOfflineMode) "OFFLINE MODE"
                else if (state.isEffectivelyOnline) "ONLINE"
                else "NO NETWORK",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 8.sp,
              fontWeight = FontWeight.Bold,
              color = Color.White,
              modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            )
          }
        }

        // Quick Mode Launchers (AI Chat, Phone Operator, Health)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(0.9.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable { onNavigateMode(ShowroomViewMode.AI_CHAT) }
                .testTag("open_ai_chat_button"),
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
              modifier = Modifier.padding(4.dp),
            ) {
              Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "AI Chat", tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
              Text("Chat", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(0.9.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable { onNavigateMode(ShowroomViewMode.DEVICE_OPERATOR) }
                .testTag("open_phone_operator_button"),
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
              modifier = Modifier.padding(4.dp),
            ) {
              Icon(Icons.Rounded.PhoneAndroid, contentDescription = "Phone Operator", tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
              Text("Ops", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(0.9.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable { onNavigateMode(ShowroomViewMode.HEALTH_DASHBOARD) }
                .testTag("open_health_dashboard_button"),
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
              modifier = Modifier.padding(4.dp),
            ) {
              Icon(Icons.Rounded.MonitorHeart, contentDescription = "Phone Health", tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
              Text("Health", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }
        }

        // Rotation Speed & Orbit Controls
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Orbit Speed ${(state.orbitSpeedMultiplier * 10).roundToInt() / 10f}x",
            style = MaterialTheme.typography.labelSmall,
            color = JarvisColors.TextSecondary,
          )
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onAdjustSpeed(-0.3f) }) {
              Icon(Icons.Rounded.Remove, contentDescription = "Decrease rotation speed", tint = JarvisColors.GoldBright)
            }
            IconButton(onClick = { onAdjustSpeed(0.3f) }) {
              Icon(Icons.Rounded.Add, contentDescription = "Increase rotation speed", tint = JarvisColors.GoldBright)
            }
          }
        }

        // Auto Orbit, Zoom, Reset Row
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            shape = CircleShape,
            color = if (state.autoOrbit) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
            modifier =
              Modifier.heightIn(min = 48.dp)
                .clickable(onClick = onToggleAutoOrbit)
                .testTag("toggle_orbit_button"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = if (state.autoOrbit) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = "Toggle Orbit",
                tint = if (state.autoOrbit) JarvisColors.ObsidianBg else JarvisColors.GoldBright,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = if (state.autoOrbit) "Orbit On" else "Paused",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (state.autoOrbit) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
              )
            }
          }

          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onZoomChange(-0.10f) }) {
              Icon(Icons.Rounded.Remove, contentDescription = "Zoom out", tint = JarvisColors.TextSecondary)
            }
            IconButton(onClick = { onZoomChange(0.10f) }) {
              Icon(Icons.Rounded.Add, contentDescription = "Zoom in", tint = JarvisColors.TextSecondary)
            }
            IconButton(onClick = onResetCamera) {
              Icon(Icons.Rounded.Refresh, contentDescription = "Reset camera", tint = JarvisColors.GoldBright)
            }
          }
        }

        // Style Variants
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DesignStyleVariant.entries.forEach { variant ->
            val active = state.activeVariant == variant
            Box(
              modifier =
                Modifier.weight(1f)
                  .heightIn(min = 48.dp)
                  .clip(RoundedCornerShape(10.dp))
                  .background(if (active) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated)
                  .clickable { onSelectGlobalVariant(variant) }
                  .padding(horizontal = 4.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = variant.label.substringBefore(" "),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (active) JarvisColors.ObsidianBg else JarvisColors.TextSecondary,
              )
            }
          }
        }

        // Compare Mode & Replay Intro Row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(1.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClick = onOpenCompare)
                .testTag("open_compare_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 8.dp),
            ) {
              Icon(Icons.Rounded.Compare, contentDescription = "Compare", tint = JarvisColors.GoldBright, modifier = Modifier.size(15.dp))
              Spacer(modifier = Modifier.width(5.dp))
              Text("Compare", style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextPrimary)
            }
          }

          Surface(
            shape = RoundedCornerShape(12.dp),
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(1.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClick = onReplayStartup)
                .testTag("replay_startup_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 8.dp),
            ) {
              Icon(Icons.Rounded.Replay, contentDescription = "Replay Startup", tint = JarvisColors.GoldBright, modifier = Modifier.size(15.dp))
              Spacer(modifier = Modifier.width(5.dp))
              Text("Intro", style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextPrimary)
            }
          }
        }
      }
    }
  }
}
