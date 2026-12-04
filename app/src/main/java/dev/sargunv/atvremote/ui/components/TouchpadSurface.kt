package dev.sargunv.atvremote.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.NavigationMode
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.TouchPhase
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Tactile hero surface supporting both smooth Siri-Remote-style touchpad gestures (`_hidT`) and a
 * sculpted circular D-pad clickwheel.
 */
@Composable
fun NavigationPad(
  mode: NavigationMode,
  enabled: Boolean,
  hapticsEnabled: Boolean,
  onTouch: (x: Int, y: Int, phase: TouchPhase) -> Unit,
  onClick: () -> Unit,
  onButton: (RemoteButton, Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  AnimatedContent(
    targetState = mode,
    transitionSpec = {
      (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith
        (fadeOut() + scaleOut(targetScale = 0.96f))
    },
    label = "nav-pad-mode",
    modifier = modifier,
  ) { currentMode ->
    when (currentMode) {
      NavigationMode.Touchpad ->
        TouchpadSurface(
          enabled = enabled,
          hapticsEnabled = hapticsEnabled,
          onTouch = onTouch,
          onClick = onClick,
          onLongClick = { onButton(RemoteButton.Select, 800L) },
          modifier = Modifier.fillMaxSize(),
        )
      NavigationMode.DPad ->
        DPadWheel(
          enabled = enabled,
          hapticsEnabled = hapticsEnabled,
          onButton = onButton,
          modifier = Modifier.fillMaxSize(),
        )
    }
  }
}

@Composable
private fun TouchpadSurface(
  enabled: Boolean,
  hapticsEnabled: Boolean,
  onTouch: (x: Int, y: Int, phase: TouchPhase) -> Unit,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val view = LocalView.current
  val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val outlineColor = MaterialTheme.colorScheme.outlineVariant
  val glowColor = MaterialTheme.colorScheme.primary
  val guideColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)

  var touchPos by remember { mutableStateOf<Offset?>(null) }
  var isPressed by remember { mutableStateOf(false) }
  var padSize by remember { mutableStateOf(IntSize.Zero) }

  val glowAlpha by
    animateFloatAsState(
      targetValue = if (isPressed) 0.26f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "touch-glow",
    )

  fun mapToCompanionCoord(pos: Offset): Pair<Int, Int> {
    val w = padSize.width.coerceAtLeast(1).toFloat()
    val h = padSize.height.coerceAtLeast(1).toFloat()
    val cx = ((pos.x / w) * 1000f).roundToInt().coerceIn(0, 1000)
    val cy = ((pos.y / h) * 1000f).roundToInt().coerceIn(0, 1000)
    return cx to cy
  }

  val shape = RoundedCornerShape(36.dp)
  Box(
    modifier =
      modifier
        .clip(shape)
        .background(surfaceColor)
        .border(1.dp, outlineColor.copy(alpha = 0.7f), shape)
        .onSizeChanged { padSize = it }
        .pointerInput(enabled, hapticsEnabled) {
          if (!enabled) return@pointerInput
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val downTime = System.currentTimeMillis()
            val startPos = down.position
            var lastSentMs = downTime
            var lastHapticPos = startPos
            var maxDrift = 0f
            var didLongPress = false

            isPressed = true
            touchPos = startPos
            val (sx, sy) = mapToCompanionCoord(startPos)
            onTouch(sx, sy, TouchPhase.Press)

            var latestPos = startPos
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Main)
              val change = event.changes.firstOrNull { it.id == down.id } ?: break
              latestPos = change.position
              touchPos = latestPos

              val drift = hypot(latestPos.x - startPos.x, latestPos.y - startPos.y)
              if (drift > maxDrift) maxDrift = drift

              if (!change.pressed) {
                val elapsed = System.currentTimeMillis() - downTime
                val (ex, ey) = mapToCompanionCoord(latestPos)
                onTouch(ex, ey, TouchPhase.Release)
                isPressed = false

                if (!didLongPress && maxDrift < 22f) {
                  if (elapsed >= 520L) {
                    if (hapticsEnabled) {
                      view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    onLongClick()
                  } else {
                    if (hapticsEnabled) {
                      val code =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                          HapticFeedbackConstants.CONFIRM
                        } else {
                          HapticFeedbackConstants.KEYBOARD_TAP
                        }
                      view.performHapticFeedback(code)
                    }
                    onClick()
                  }
                }
                break
              }

              val now = System.currentTimeMillis()
              if (maxDrift < 22f && !didLongPress && now - downTime >= 600L) {
                didLongPress = true
                if (hapticsEnabled) {
                  view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                onLongClick()
              }

              // Stream touch coordinates at ~60Hz while dragging.
              if (now - lastSentMs >= 16L) {
                lastSentMs = now
                val (cx, cy) = mapToCompanionCoord(latestPos)
                onTouch(cx, cy, TouchPhase.Hold)
              }

              // Subtle detent ticks while swiping across the trackpad.
              if (
                hapticsEnabled &&
                  hypot(latestPos.x - lastHapticPos.x, latestPos.y - lastHapticPos.y) >= 130f
              ) {
                lastHapticPos = latestPos
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
              }
            }
          }
        },
    contentAlignment = Alignment.Center,
  ) {
    // Tactile edge dots & live radial touch glow.
    Canvas(modifier = Modifier.fillMaxSize()) {
      val inset = 22.dp.toPx()
      val r = 2.5.dp.toPx()
      drawCircle(guideColor, r, Offset(size.width / 2f, inset))
      drawCircle(guideColor, r, Offset(size.width / 2f, size.height - inset))
      drawCircle(guideColor, r, Offset(inset, size.height / 2f))
      drawCircle(guideColor, r, Offset(size.width - inset, size.height / 2f))

      val p = touchPos
      if (p != null && glowAlpha > 0.005f) {
        drawCircle(
          brush =
            Brush.radialGradient(
              colors = listOf(glowColor.copy(alpha = glowAlpha), Color.Transparent),
              center = p,
              radius = 120.dp.toPx(),
            ),
          radius = 120.dp.toPx(),
          center = p,
        )
      }
    }

    if (!enabled) {
      Text(
        text = "Connect an Apple TV",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
      )
    }
  }
}

@Composable
private fun DPadWheel(
  enabled: Boolean,
  hapticsEnabled: Boolean,
  onButton: (RemoteButton, Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val view = LocalView.current

  fun trigger(btn: RemoteButton, holdMs: Long = 30L) {
    if (!enabled) return
    if (hapticsEnabled) {
      view.performHapticFeedback(
        if (holdMs > 300L) HapticFeedbackConstants.LONG_PRESS
        else HapticFeedbackConstants.CLOCK_TICK,
      )
    }
    onButton(btn, holdMs)
  }

  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 2.dp,
      modifier =
        Modifier.aspectRatio(1f)
          .padding(8.dp)
          .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), CircleShape),
    ) {
      Box(modifier = Modifier.fillMaxSize()) {
        DPadDirectionButton(
          icon = Icons.Rounded.KeyboardArrowUp,
          contentDescription = "Up",
          enabled = enabled,
          onClick = { trigger(RemoteButton.Up) },
          onLongClick = { trigger(RemoteButton.Up, 500L) },
          modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
        )
        DPadDirectionButton(
          icon = Icons.Rounded.KeyboardArrowDown,
          contentDescription = "Down",
          enabled = enabled,
          onClick = { trigger(RemoteButton.Down) },
          onLongClick = { trigger(RemoteButton.Down, 500L) },
          modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        )
        DPadDirectionButton(
          icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
          contentDescription = "Left",
          enabled = enabled,
          onClick = { trigger(RemoteButton.Left) },
          onLongClick = { trigger(RemoteButton.Left, 500L) },
          modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp),
        )
        DPadDirectionButton(
          icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
          contentDescription = "Right",
          enabled = enabled,
          onClick = { trigger(RemoteButton.Right) },
          onLongClick = { trigger(RemoteButton.Right, 500L) },
          modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
        )

        // Sculpted center Select pill
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier =
            Modifier.align(Alignment.Center)
              .size(96.dp)
              .clip(CircleShape)
              .combinedClickable(
                enabled = enabled,
                onClick = { trigger(RemoteButton.Select) },
                onLongClick = { trigger(RemoteButton.Select, 800L) },
              ),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text(
              text = "OK",
              style = MaterialTheme.typography.titleMedium,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DPadDirectionButton(
  icon: ImageVector,
  contentDescription: String,
  enabled: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .size(68.dp)
        .clip(CircleShape)
        .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.9f else 0.35f),
      modifier = Modifier.size(34.dp),
    )
  }
}
