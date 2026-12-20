package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.DesignStyleVariant
import com.example.model.ShowroomScreenId
import com.example.model.ShowroomUiState
import com.example.ui.components.HolographicScreenCard
import com.example.ui.components.PreviewInteractionCallbacks
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun EnlargedInspectorScreen(
  state: ShowroomUiState,
  callbacks: PreviewInteractionCallbacks,
  onReturnToShowroom: () -> Unit,
  onStepScreen: (Int) -> Unit,
  onDragTilt: (Float, Float) -> Unit,
  onResetTilt: () -> Unit,
  onSelectScreenVariant: (ShowroomScreenId, DesignStyleVariant) -> Unit,
  onToggleShortlist: (ShowroomScreenId) -> Unit,
  onOpenCompare: () -> Unit,
) {
  BackHandler(onBack = onReturnToShowroom)

  val screen = state.focusedScreen
  val variant = state.variantFor(screen)
  val shortlisted = screen in state.shortlistedScreens

  Box(modifier = Modifier.fillMaxSize()) {
    StarkLabBackdrop(orbitYawDeg = state.inspectorTiltY * 2f, orbitPitchDeg = state.inspectorTiltX * 0.5f)

    Column(
      modifier =
        Modifier.fillMaxSize()
          .statusBarsPadding()
          .navigationBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
        // Top Return & Navigation Bar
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
                .testTag("return_showroom_button"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Return to Showroom",
                tint = JarvisColors.GoldBright,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Showroom",
                style = MaterialTheme.typography.labelLarge,
                color = JarvisColors.TextPrimary,
              )
            }
          }

          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onStepScreen(-1) }) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Previous Screen", tint = JarvisColors.GoldBright)
            }
            Text(
              text = "${screen.number} / 10",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold,
              color = JarvisColors.GoldBright,
            )
            IconButton(onClick = { onStepScreen(1) }) {
              Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Next Screen", tint = JarvisColors.GoldBright)
            }
          }

          Surface(
            shape = CircleShape,
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(1.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.heightIn(min = 48.dp)
                .clickable(onClick = onOpenCompare)
                .testTag("inspector_compare_button"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Rounded.Compare, contentDescription = "Compare", tint = JarvisColors.GoldBright, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("Compare", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Screen Title & Description
        Text(
          text = screen.title,
          style = MaterialTheme.typography.headlineMedium,
          color = JarvisColors.TextPrimary,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = screen.description,
          style = MaterialTheme.typography.bodyMedium,
          color = JarvisColors.TextSecondary,
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 3D Rotatable Holographic Interface Frame
        Box(
          modifier =
            Modifier.fillMaxWidth()
              .pointerInput(screen) {
                detectDragGestures { change, dragAmount ->
                  change.consume()
                  onDragTilt(dragAmount.x, dragAmount.y)
                }
              },
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier =
              Modifier.widthIn(max = 360.dp)
                .fillMaxWidth()
                .height(380.dp)
                .graphicsLayer {
                  rotationX = state.inspectorTiltX
                  rotationY = state.inspectorTiltY
                  cameraDistance = 16f * density
                }
                .shadow(
                  elevation = 24.dp,
                  shape = RoundedCornerShape(24.dp),
                  ambientColor = JarvisColors.GoldPrimary,
                  spotColor = JarvisColors.AmberWarm,
                )
                .border(
                  width = 2.dp,
                  brush =
                    Brush.linearGradient(
                      listOf(
                        JarvisColors.GoldBright,
                        JarvisColors.AmberWarm.copy(alpha = 0.4f),
                        JarvisColors.GoldBright,
                      )
                    ),
                  shape = RoundedCornerShape(24.dp),
                ),
          ) {
            HolographicScreenCard(
              screen = screen,
              variant = variant,
              state = state,
              interactive = true,
              callbacks = callbacks,
              modifier = Modifier.fillMaxSize(),
            )
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3D Rotation Hint & Reset Angle
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ViewInAr, contentDescription = null, tint = JarvisColors.GoldPrimary, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = "Drag frame to rotate 3D • Yaw ${state.inspectorTiltY.toInt()}° / Pitch ${state.inspectorTiltX.toInt()}°",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 10.sp,
              color = JarvisColors.TextMuted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Surface(
            shape = CircleShape,
            color = JarvisColors.SurfaceElevated,
            modifier =
              Modifier.heightIn(min = 48.dp)
                .clickable(onClick = onResetTilt)
                .testTag("reset_tilt_button"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Rounded.Refresh, contentDescription = "Reset tilt", tint = JarvisColors.GoldBright, modifier = Modifier.size(15.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("Reset 3D", style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextPrimary)
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Design Selection System: Style Variant & Shortlist Controls
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = JarvisColors.SurfaceDark,
          border = BorderStroke(1.dp, JarvisColors.BorderGold),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Design Variant Selection",
                style = MaterialTheme.typography.titleMedium,
                color = JarvisColors.TextPrimary,
              )
              Surface(
                shape = CircleShape,
                color = if (shortlisted) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
                border = BorderStroke(1.dp, JarvisColors.GoldPrimary),
                modifier =
                  Modifier.heightIn(min = 48.dp)
                    .clickable { onToggleShortlist(screen) }
                    .testTag("shortlist_toggle_button"),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = if (shortlisted) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = "Shortlist design",
                    tint = if (shortlisted) JarvisColors.ObsidianBg else JarvisColors.GoldBright,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(
                    text = if (shortlisted) "Selected ✓" else "Select Design",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (shortlisted) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
                  )
                }
              }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              DesignStyleVariant.entries.forEach { v ->
                val active = variant == v
                Surface(
                  shape = RoundedCornerShape(14.dp),
                  color = if (active) JarvisColors.GoldPrimary.copy(alpha = 0.22f) else JarvisColors.ObsidianBg,
                  border =
                    BorderStroke(
                      1.dp,
                      if (active) JarvisColors.GoldBright else JarvisColors.BorderGold,
                    ),
                  modifier =
                    Modifier.weight(1f)
                      .heightIn(min = 56.dp)
                      .clickable { onSelectScreenVariant(screen, v) }
                      .testTag("inspector_variant_${v.name.lowercase()}"),
                ) {
                  Column(
                    modifier = Modifier.padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                  ) {
                    Text(
                      text = v.label,
                      style = MaterialTheme.typography.labelSmall,
                      fontWeight = FontWeight.Bold,
                      color = if (active) JarvisColors.GoldBright else JarvisColors.TextPrimary,
                      maxLines = 1,
                    )
                    Text(
                      text = v.subtitle,
                      fontSize = 9.sp,
                      color = JarvisColors.TextMuted,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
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
}
