package dev.sargunv.atvremote.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.TouchPhase
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private enum class RingDirection(val button: RemoteButton, val startAngleDeg: Float) {
  Up(RemoteButton.Up, -135f),
  Right(RemoteButton.Right, -45f),
  Down(RemoteButton.Down, 45f),
  Left(RemoteButton.Left, 135f),
}

/**
 * Siri-Remote-style Clickpad: the outer directional ring and center OK disc are click-sensitive for
 * discrete navigation while the entire surface acts as a continuous tvOS `_hidT` trackpad backed by
 * [AppleVirtualTouchpad].
 *
 * - Tap center OK -> Select; hold center OK -> long-press Select.
 * - Tap outer ring N/S/E/W -> discrete Up/Down/Left/Right; hold -> auto-repeat.
 * - Drag anywhere past 10 dp -> smooth tvOS `_hidT` gliding with hardware timestamps.
 */
@Composable
fun NavigationPad(
  enabled: Boolean,
  hapticsEnabled: Boolean,
  onTouch: (x: Int, y: Int, phase: TouchPhase, timestampNs: Long?) -> Unit,
  onClick: () -> Unit,
  onButton: (RemoteButton, Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val view = LocalView.current
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()

  val ringSurface = MaterialTheme.colorScheme.surfaceContainerHigh
  val outlineColor = MaterialTheme.colorScheme.outlineVariant
  val primaryColor = MaterialTheme.colorScheme.primary
  val centerColor = MaterialTheme.colorScheme.primaryContainer
  val centerPressedColor = MaterialTheme.colorScheme.primary
  val onCenterColor = MaterialTheme.colorScheme.onPrimaryContainer
  val onCenterPressedColor = MaterialTheme.colorScheme.onPrimary
  val arrowIdleColor =
    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.78f else 0.3f)

  var padSize by remember { mutableStateOf(IntSize.Zero) }
  var touchPos by remember { mutableStateOf<Offset?>(null) }
  var isPressed by remember { mutableStateOf(false) }
  var centerPressed by remember { mutableStateOf(false) }
  var pressedRingDirection by remember { mutableStateOf<RingDirection?>(null) }

  val glowAlpha by
    animateFloatAsState(
      targetValue = if (isPressed) 0.24f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "clickpad-glow",
    )

  fun hapticTick() {
    if (hapticsEnabled) {
      view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
  }

  fun hapticConfirm() {
    if (hapticsEnabled) {
      val code =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
        else HapticFeedbackConstants.KEYBOARD_TAP
      view.performHapticFeedback(code)
    }
  }

  fun hapticLongPress() {
    if (hapticsEnabled) {
      view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }
  }

  fun directionFromOffset(dx: Float, dy: Float): RingDirection =
    if (abs(dx) >= abs(dy)) {
      if (dx >= 0f) RingDirection.Right else RingDirection.Left
    } else {
      if (dy >= 0f) RingDirection.Down else RingDirection.Up
    }

  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    Surface(
      shape = CircleShape,
      color = ringSurface,
      tonalElevation = 2.dp,
      modifier =
        Modifier.aspectRatio(1f)
          .padding(6.dp)
          .clip(CircleShape)
          .border(1.dp, outlineColor.copy(alpha = 0.75f), CircleShape)
          .semantics { contentDescription = "Apple TV Clickpad" }
          .onSizeChanged { padSize = it }
          .pointerInput(enabled, hapticsEnabled) {
            if (!enabled) return@pointerInput

            // Matches Apple's `TouchToSelectTravelDistance = 10 pt` and visual 96.dp OK disc.
            val dragSlopPx = with(density) { 10.dp.toPx() }
            val okRadiusPx = with(density) { 48.dp.toPx() }
            val glideHapticStepPx = with(density) { 42.dp.toPx() }
            val metrics = context.resources.displayMetrics
            val virtualPad =
              AppleVirtualTouchpad(
                xdpi = metrics.xdpi,
                ydpi = metrics.ydpi,
                fallbackDensityDpi = metrics.densityDpi.toFloat(),
              )

            awaitEachGesture {
              val down = awaitFirstDown(requireUnconsumed = false)
              val startPos = down.position
              val center = Offset(padSize.width / 2f, padSize.height / 2f)
              val startedInCenter =
                hypot(startPos.x - center.x, startPos.y - center.y) <= okRadiusPx
              val initialRingDir =
                if (startedInCenter) null
                else directionFromOffset(startPos.x - center.x, startPos.y - center.y)

              isPressed = true
              touchPos = startPos
              centerPressed = startedInCenter
              pressedRingDirection = initialRingDir

              var isGliding = false
              var didLongPress = false
              var lastPos = startPos
              var lastTimeMs = down.uptimeMillis
              var lastGlideHapticPos = startPos

              virtualPad.begin(startPos.x, startPos.y, down.uptimeMillis)

              var holdJob: Job? = scope.launch {
                if (startedInCenter) {
                  delay(550L)
                  if (!isGliding && isActive) {
                    didLongPress = true
                    hapticLongPress()
                    onButton(RemoteButton.Select, 800L)
                  }
                } else if (initialRingDir != null) {
                  delay(340L)
                  if (!isGliding && isActive) {
                    didLongPress = true
                    hapticTick()
                    onButton(initialRingDir.button, 30L)
                    while (isActive && !isGliding) {
                      delay(150L)
                      hapticTick()
                      onButton(initialRingDir.button, 30L)
                    }
                  }
                }
              }

              try {
                while (true) {
                  val event = awaitPointerEvent(PointerEventPass.Main)
                  val change = event.changes.firstOrNull { it.id == down.id } ?: break
                  val pos = change.position
                  val timeMs = change.uptimeMillis
                  touchPos = pos
                  lastPos = pos
                  lastTimeMs = timeMs

                  if (!isGliding && hypot(pos.x - startPos.x, pos.y - startPos.y) >= dragSlopPx) {
                    isGliding = true
                    centerPressed = false
                    pressedRingDirection = null
                    holdJob?.cancel()
                    holdJob = null
                  }

                  if (!change.pressed) {
                    if (isGliding) {
                      if (!virtualPad.isActive) {
                        virtualPad.move(pos.x, pos.y, timeMs) { ev ->
                          onTouch(ev.x, ev.y, ev.phase, ev.timestampNs)
                        }
                      }
                      virtualPad.end(pos.x, pos.y, timeMs) { ev ->
                        onTouch(ev.x, ev.y, ev.phase, ev.timestampNs)
                      }
                    } else if (!didLongPress) {
                      if (startedInCenter) {
                        hapticConfirm()
                        onClick()
                      } else if (initialRingDir != null) {
                        hapticTick()
                        onButton(initialRingDir.button, 30L)
                      }
                    }
                    break
                  }

                  if (isGliding) {
                    virtualPad.move(pos.x, pos.y, timeMs) { ev ->
                      onTouch(ev.x, ev.y, ev.phase, ev.timestampNs)
                    }
                    if (
                      hypot(pos.x - lastGlideHapticPos.x, pos.y - lastGlideHapticPos.y) >=
                        glideHapticStepPx
                    ) {
                      lastGlideHapticPos = pos
                      hapticTick()
                    }
                  }
                }
              } finally {
                holdJob?.cancel()
                if (virtualPad.isActive) {
                  virtualPad.end(lastPos.x, lastPos.y, lastTimeMs) { ev ->
                    onTouch(ev.x, ev.y, ev.phase, ev.timestampNs)
                  }
                }
                isPressed = false
                centerPressed = false
                pressedRingDirection = null
              }
            }
          },
    ) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val radius = minOf(size.width, size.height) / 2f
          val center = Offset(size.width / 2f, size.height / 2f)

          // Directional wedge highlights only during discrete outer-ring press/hold.
          val dir = pressedRingDirection
          if (dir != null && isPressed && !centerPressed) {
            drawArc(
              color = primaryColor.copy(alpha = 0.22f),
              startAngle = dir.startAngleDeg,
              sweepAngle = 90f,
              useCenter = true,
              topLeft = Offset(center.x - radius, center.y - radius),
              size = Size(radius * 2f, radius * 2f),
            )
          }

          val p = touchPos
          if (p != null && glowAlpha > 0.005f) {
            drawCircle(
              brush =
                Brush.radialGradient(
                  colors = listOf(primaryColor.copy(alpha = glowAlpha), Color.Transparent),
                  center = p,
                  radius = 96.dp.toPx(),
                ),
              radius = 96.dp.toPx(),
              center = p,
            )
          }
        }

        Icon(
          imageVector = Icons.Rounded.KeyboardArrowUp,
          contentDescription = "Up",
          tint =
            if (pressedRingDirection == RingDirection.Up && isPressed) primaryColor
            else arrowIdleColor,
          modifier = Modifier.align(Alignment.TopCenter).padding(top = 20.dp).size(32.dp),
        )
        Icon(
          imageVector = Icons.Rounded.KeyboardArrowDown,
          contentDescription = "Down",
          tint =
            if (pressedRingDirection == RingDirection.Down && isPressed) primaryColor
            else arrowIdleColor,
          modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).size(32.dp),
        )
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
          contentDescription = "Left",
          tint =
            if (pressedRingDirection == RingDirection.Left && isPressed) primaryColor
            else arrowIdleColor,
          modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp).size(32.dp),
        )
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
          contentDescription = "Right",
          tint =
            if (pressedRingDirection == RingDirection.Right && isPressed) primaryColor
            else arrowIdleColor,
          modifier = Modifier.align(Alignment.CenterEnd).padding(end = 20.dp).size(32.dp),
        )

        Surface(
          shape = CircleShape,
          color = if (centerPressed) centerPressedColor else centerColor,
          contentColor = if (centerPressed) onCenterPressedColor else onCenterColor,
          tonalElevation = 4.dp,
          modifier = Modifier.size(96.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text(
              text = if (enabled) "OK" else "—",
              style = MaterialTheme.typography.titleMedium,
            )
          }
        }
      }
    }
  }
}
