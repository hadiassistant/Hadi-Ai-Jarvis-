package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
fun CompareDesignsScreen(
  state: ShowroomUiState,
  callbacks: PreviewInteractionCallbacks,
  onReturnToShowroom: () -> Unit,
  onSelectLeftScreen: (ShowroomScreenId) -> Unit,
  onSelectRightScreen: (ShowroomScreenId) -> Unit,
  onSelectLeftVariant: (DesignStyleVariant) -> Unit,
  onSelectRightVariant: (DesignStyleVariant) -> Unit,
  onOpenEnlarged: (ShowroomScreenId) -> Unit,
  onToggleShortlist: (ShowroomScreenId) -> Unit,
) {
  BackHandler(onBack = onReturnToShowroom)

  Box(modifier = Modifier.fillMaxSize()) {
    StarkLabBackdrop(orbitYawDeg = 18f, orbitPitchDeg = 4f)

    Column(
      modifier =
        Modifier.fillMaxSize()
          .statusBarsPadding()
          .navigationBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 14.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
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
                .testTag("compare_return_button"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = JarvisColors.GoldBright, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Showroom", style = MaterialTheme.typography.labelLarge, color = JarvisColors.TextPrimary)
            }
          }

          Column(horizontalAlignment = Alignment.End) {
            Text(
              text = "SIDE-BY-SIDE COMPARE",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 11.sp,
              fontWeight = FontWeight.Bold,
              color = JarvisColors.GoldBright,
            )
            Text(
              text = "${state.shortlistedScreens.size}/10 shortlisted",
              style = MaterialTheme.typography.labelSmall,
              color = JarvisColors.TextSecondary,
            )
          }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Side-by-side 3D Perspective Comparison Rig
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          CompareSlotColumn(
            slotLabel = "SLOT A",
            screen = state.compareLeft,
            variant = state.compareLeftVariant,
            tiltY = 8f,
            state = state,
            callbacks = callbacks,
            onSelectVariant = onSelectLeftVariant,
            onInspect = { onOpenEnlarged(state.compareLeft) },
            onToggleShortlist = { onToggleShortlist(state.compareLeft) },
            modifier = Modifier.weight(1f),
          )

          CompareSlotColumn(
            slotLabel = "SLOT B",
            screen = state.compareRight,
            variant = state.compareRightVariant,
            tiltY = -8f,
            state = state,
            callbacks = callbacks,
            onSelectVariant = onSelectRightVariant,
            onInspect = { onOpenEnlarged(state.compareRight) },
            onToggleShortlist = { onToggleShortlist(state.compareRight) },
            modifier = Modifier.weight(1f),
          )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Screen Pickers for Slot A and Slot B
        Text("Swap Slot A Screen", style = MaterialTheme.typography.labelLarge, color = JarvisColors.GoldBright)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(ShowroomScreenId.entries) { screen ->
            val selected = state.compareLeft == screen
            Surface(
              shape = CircleShape,
              color = if (selected) JarvisColors.GoldPrimary else JarvisColors.SurfaceDark,
              border = BorderStroke(1.dp, if (selected) JarvisColors.GoldBright else JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onSelectLeftScreen(screen) },
            ) {
              Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(
                  text = "${screen.number}. ${screen.shortLabel}",
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.Bold,
                  color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text("Swap Slot B Screen", style = MaterialTheme.typography.labelLarge, color = JarvisColors.AmberWarm)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(ShowroomScreenId.entries) { screen ->
            val selected = state.compareRight == screen
            Surface(
              shape = CircleShape,
              color = if (selected) JarvisColors.AmberWarm else JarvisColors.SurfaceDark,
              border = BorderStroke(1.dp, if (selected) JarvisColors.GoldBright else JarvisColors.BorderGold),
              modifier = Modifier.heightIn(min = 48.dp).clickable { onSelectRightScreen(screen) },
            ) {
              Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(
                  text = "${screen.number}. ${screen.shortLabel}",
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.Bold,
                  color = if (selected) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CompareSlotColumn(
  slotLabel: String,
  screen: ShowroomScreenId,
  variant: DesignStyleVariant,
  tiltY: Float,
  state: ShowroomUiState,
  callbacks: PreviewInteractionCallbacks,
  onSelectVariant: (DesignStyleVariant) -> Unit,
  onInspect: () -> Unit,
  onToggleShortlist: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shortlisted = screen in state.shortlistedScreens
  Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      text = "$slotLabel • ${screen.shortLabel.uppercase()}",
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 10.sp,
      fontWeight = FontWeight.Bold,
      color = JarvisColors.GoldBright,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Spacer(modifier = Modifier.height(6.dp))

    Box(
      modifier =
        Modifier.fillMaxWidth()
          .height(270.dp)
          .graphicsLayer {
            rotationY = tiltY
            cameraDistance = 14f * density
          }
          .clickable(onClick = onInspect),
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

    Spacer(modifier = Modifier.height(8.dp))

    // Variant Mini Switcher
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      DesignStyleVariant.entries.forEach { v ->
        val active = variant == v
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = if (active) JarvisColors.GoldPrimary else JarvisColors.SurfaceDark,
          border = BorderStroke(1.dp, if (active) JarvisColors.GoldBright else JarvisColors.BorderGold),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable { onSelectVariant(v) },
        ) {
          Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(
              text = v.label.substringBefore(" "),
              fontSize = 9.sp,
              fontWeight = FontWeight.Bold,
              color = if (active) JarvisColors.ObsidianBg else JarvisColors.TextSecondary,
              maxLines = 1,
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(6.dp))

    Surface(
      shape = CircleShape,
      color = if (shortlisted) JarvisColors.GoldPrimary else JarvisColors.SurfaceElevated,
      border = BorderStroke(1.dp, JarvisColors.GoldPrimary),
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onToggleShortlist),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier.padding(horizontal = 8.dp),
      ) {
        Icon(
          Icons.Rounded.Star,
          contentDescription = null,
          tint = if (shortlisted) JarvisColors.ObsidianBg else JarvisColors.GoldBright,
          modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
          text = if (shortlisted) "Picked" else "Pick Design",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          color = if (shortlisted) JarvisColors.ObsidianBg else JarvisColors.TextPrimary,
        )
      }
    }
  }
}
