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
import dev.sargunv.atvremote.data.NavigationMode
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.TouchPhase
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private enum class PadDirection(val button: RemoteButton, val startAngleDeg: Float) {
  Up(RemoteButton.Up, -135f),
  Right(RemoteButton.Right, -45f),
  Down(RemoteButton.Down, 45f),
  Left(RemoteButton.Left, 135f),
}

/**
 * Unified Siri-Remote-inspired Clickpad: the circular directional ring and center OK disc are
 * touch-sensitive across the entire surface.
 *
 * - Tap center OK -> Select (hold -> long-press Select).
 * - Tap or hold outer ring N/S/E/W -> crisp discrete Up/Down/Left/Right (with auto-repeat).
 * - Swipe anywhere:
 *     - [NavigationMode.FlickPad]: T9-style directional flick-wheel around OK (crisp steps + edge
 *       hold repeat).
 *     - [NavigationMode.GlidePad]: smooth relative-delta tvOS `_hidT` touchpad with strict FIFO
 *       ordering and automatic edge re-centering.
 */
@Composable
fun NavigationPad(
  mode: NavigationMode,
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
  var activeDirection by remember { mutableStateOf<PadDirection?>(null) }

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

  fun directionFromOffset(dx: Float, dy: Float): PadDirection =
    if (abs(dx) >= abs(dy)) {
      if (dx >= 0f) PadDirection.Right else PadDirection.Left
    } else {
      if (dy >= 0f) PadDirection.Down else PadDirection.Up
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
          .pointerInput(mode, enabled, hapticsEnabled) {
            if (!enabled) return@pointerInput

            val tapSlopPx = with(density) { 10.dp.toPx() }
            val okRadiusPx = with(density) { 48.dp.toPx() }
            val flickThresholdPx = with(density) { 36.dp.toPx() }
            val flickStepPx = with(density) { 34.dp.toPx() }
            val holdRepeatRadiusPx = with(density) { 54.dp.toPx() }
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

              isPressed = true
              touchPos = startPos
              centerPressed = startedInCenter
              activeDirection =
                if (startedInCenter) null
                else directionFromOffset(startPos.x - center.x, startPos.y - center.y)

              var hasDragged = false
              var didLongPress = false
              var repeatJob: Job? = null

              // Flick-pad state
              var flickAnchor = startPos
              var heldFlickDir: PadDirection? = null

              // Glide-pad (`_hidT`) state — Apple TVRUIStandardTouchProcessor virtual bounding box
              virtualPad.begin(startPos.x, startPos.y, down.uptimeMillis)
              var lastPos = startPos
              var lastTimeMs = down.uptimeMillis
              var lastGlideHapticPos = startPos

              // Start hold timer for either center long-press Select or ring hold auto-repeat
              repeatJob = scope.launch {
                if (startedInCenter) {
                  delay(550L)
                  if (!hasDragged && isActive) {
                    didLongPress = true
                    hapticLongPress()
                    onButton(RemoteButton.Select, 800L)
                  }
                } else {
                  val ringDir = activeDirection ?: return@launch
                  delay(340L)
                  if (!hasDragged && isActive) {
                    didLongPress = true
                    hapticTick()
                    onButton(ringDir.button, 30L)
                    while (isActive && !hasDragged) {
                      delay(150L)
                      hapticTick()
                      onButton(ringDir.button, 30L)
                    }
                  }
                }
              }

              var flickRepeatJob: Job? = null

              try {
                while (true) {
                  val event = awaitPointerEvent(PointerEventPass.Main)
                  val change = event.changes.firstOrNull { it.id == down.id } ?: break
                  val pos = change.position
                  val timeMs = change.uptimeMillis
                  touchPos = pos
                  lastPos = pos
                  lastTimeMs = timeMs

                  val totalDx = pos.x - startPos.x
                  val totalDy = pos.y - startPos.y
                  val totalDist = hypot(totalDx, totalDy)
                  val distFromCenter = hypot(pos.x - center.x, pos.y - center.y)

                  if (!hasDragged) {
                    val shouldStartDrag =
                      if (startedInCenter && mode == NavigationMode.FlickPad) {
                        // Stay locked on OK (no directional wedge highlight) while the thumb
                        // remains inside the OK disc and hasn't crossed the flick threshold.
                        distFromCenter > okRadiusPx || totalDist >= flickThresholdPx
                      } else {
                        totalDist >= tapSlopPx
                      }
                    if (shouldStartDrag) {
                      hasDragged = true
                      centerPressed = false
                      repeatJob?.cancel()
                      repeatJob = null
                    }
                  }

                  if (!change.pressed) {
                    if (mode == NavigationMode.GlidePad && hasDragged && !virtualPad.isActive) {
                      virtualPad.move(pos.x, pos.y, timeMs) { ev ->
                        onTouch(ev.x, ev.y, ev.phase, ev.timestampNs)
                      }
                    }
                    if (virtualPad.isActive) {
                      virtualPad.end(pos.x, pos.y, timeMs) { ev ->
                        onTouch(ev.x, ev.y, ev.phase, ev.timestampNs)
                      }
                    } else if (!hasDragged && !didLongPress) {
                      if (startedInCenter) {
                        hapticConfirm()
                        onClick()
                      } else {
                        val dir = directionFromOffset(startPos.x - center.x, startPos.y - center.y)
                        hapticTick()
                        onButton(dir.button, 30L)
                      }
                    }
                    break
                  }

                  if (!hasDragged) continue

                  when (mode) {
                    NavigationMode.FlickPad -> {
                      val dx = pos.x - flickAnchor.x
                      val dy = pos.y - flickAnchor.y
                      val stepDist = hypot(dx, dy)
                      val currentDir = directionFromOffset(totalDx, totalDy)
                      activeDirection = currentDir

                      val threshold = if (heldFlickDir == null) flickThresholdPx else flickStepPx
                      if (stepDist >= threshold) {
                        val dir = directionFromOffset(dx, dy)
                        activeDirection = dir
                        heldFlickDir = dir
                        hapticTick()
                        onButton(dir.button, 30L)
                        flickAnchor = pos

                        // If user drags past hold radius and pauses, gently continue stepping.
                        flickRepeatJob?.cancel()
                        if (totalDist >= holdRepeatRadiusPx) {
                          flickRepeatJob = scope.launch {
                            delay(340L)
                            while (isActive) {
                              hapticTick()
                              onButton(dir.button, 30L)
                              delay(165L)
                            }
                          }
                        }
                      }
                    }
                    NavigationMode.GlidePad -> {
                      // Smooth trackpad gliding uses only the soft radial thumb glow, not cardinal
                      // D-pad wedges.
                      activeDirection = null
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
                }
              } finally {
                repeatJob?.cancel()
                flickRepeatJob?.cancel()
                if (virtualPad.isActive) {
                  virtualPad.end(lastPos.x, lastPos.y, lastTimeMs) { ev ->
                    onTouch(ev.x, ev.y, ev.phase, ev.timestampNs)
                  }
                }
                isPressed = false
                centerPressed = false
                activeDirection = null
              }
            }
          },
    ) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Directional sector highlight + tactile radial touch glow + subtle ring groove
        Canvas(modifier = Modifier.fillMaxSize()) {
          val radius = minOf(size.width, size.height) / 2f
          val center = Offset(size.width / 2f, size.height / 2f)

          // Active directional wedge highlight on ring tap or flick
          val dir = activeDirection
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

          // Soft touch glow under thumb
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

        // Cardinal directional indicators on the outer click ring
        Icon(
          imageVector = Icons.Rounded.KeyboardArrowUp,
          contentDescription = "Up",
          tint =
            if (activeDirection == PadDirection.Up && isPressed) primaryColor else arrowIdleColor,
          modifier = Modifier.align(Alignment.TopCenter).padding(top = 20.dp).size(32.dp),
        )
        Icon(
          imageVector = Icons.Rounded.KeyboardArrowDown,
          contentDescription = "Down",
          tint =
            if (activeDirection == PadDirection.Down && isPressed) primaryColor else arrowIdleColor,
          modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).size(32.dp),
        )
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
          contentDescription = "Left",
          tint =
            if (activeDirection == PadDirection.Left && isPressed) primaryColor else arrowIdleColor,
          modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp).size(32.dp),
        )
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
          contentDescription = "Right",
          tint =
            if (activeDirection == PadDirection.Right && isPressed) primaryColor
            else arrowIdleColor,
          modifier = Modifier.align(Alignment.CenterEnd).padding(end = 20.dp).size(32.dp),
        )

        // Sculpted center OK disc (visual indicator; pointer handling is unified across the whole
        // pad)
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
