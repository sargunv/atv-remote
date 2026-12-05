package dev.sargunv.atvremote.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.TouchPhase
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-surface, eyes-free Apple TV trackpad modeled on iOS `TVRemoteUI` and backed by
 * [AppleVirtualTouchpad]:
 * - Glide anywhere past 10 dp -> continuous tvOS `_hidT` navigation with hardware timestamps.
 * - Tap anywhere -> Select / OK (with ripple + confirm haptic).
 * - Long-press anywhere -> long-press Select (tvOS context menu / edit mode).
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

  val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val outlineColor = MaterialTheme.colorScheme.outlineVariant
  val primaryColor = MaterialTheme.colorScheme.primary
  val dotColor =
    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.34f else 0.14f)

  var touchPos by remember { mutableStateOf<Offset?>(null) }
  var isPressed by remember { mutableStateOf(false) }
  var tapRipplePos by remember { mutableStateOf<Offset?>(null) }
  val tapRippleProgress = remember { Animatable(1f) }

  val glowAlpha by
    animateFloatAsState(
      targetValue = if (isPressed) 0.24f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "trackpad-glow",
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

  fun triggerTapRipple(at: Offset) {
    tapRipplePos = at
    scope.launch {
      tapRippleProgress.snapTo(0f)
      tapRippleProgress.animateTo(1f, animationSpec = tween(durationMillis = 280))
    }
  }

  val shape = RoundedCornerShape(36.dp)
  Surface(
    shape = shape,
    color = surfaceColor,
    tonalElevation = 2.dp,
    modifier =
      modifier
        .clip(shape)
        .border(1.dp, outlineColor.copy(alpha = 0.72f), shape)
        .semantics { contentDescription = "Apple TV Trackpad. Glide to navigate, tap to select." }
        .pointerInput(enabled, hapticsEnabled) {
          if (!enabled) return@pointerInput

          // Matches Apple's `TouchToSelectTravelDistance = 10 pt`.
          val dragSlopPx = with(density) { 10.dp.toPx() }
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

            isPressed = true
            touchPos = startPos

            var isGliding = false
            var didLongPress = false
            var lastPos = startPos
            var lastTimeMs = down.uptimeMillis
            var lastGlideHapticPos = startPos

            virtualPad.begin(startPos.x, startPos.y, down.uptimeMillis)

            var holdJob: Job? = scope.launch {
              delay(550L)
              if (!isGliding && isActive) {
                didLongPress = true
                hapticLongPress()
                triggerTapRipple(startPos)
                onButton(RemoteButton.Select, 800L)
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
                    hapticConfirm()
                    triggerTapRipple(pos)
                    onClick()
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
            }
          }
        },
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val edgeInset = 22.dp.toPx()
        val dotRadius = 2.5.dp.toPx()

        // Subtle cardinal orientation dots matching Apple TV Remote's eyes-free trackpad.
        drawCircle(dotColor, dotRadius, Offset(size.width / 2f, edgeInset))
        drawCircle(dotColor, dotRadius, Offset(size.width / 2f, size.height - edgeInset))
        drawCircle(dotColor, dotRadius, Offset(edgeInset, size.height / 2f))
        drawCircle(dotColor, dotRadius, Offset(size.width - edgeInset, size.height / 2f))

        val p = touchPos
        if (p != null && glowAlpha > 0.005f) {
          drawCircle(
            brush =
              Brush.radialGradient(
                colors = listOf(primaryColor.copy(alpha = glowAlpha), Color.Transparent),
                center = p,
                radius = 108.dp.toPx(),
              ),
            radius = 108.dp.toPx(),
            center = p,
          )
        }

        val rippleOrigin = tapRipplePos
        val progress = tapRippleProgress.value
        if (rippleOrigin != null && progress < 1f) {
          val radius = (18.dp + 76.dp * progress).toPx()
          val alpha = (1f - progress) * 0.28f
          drawCircle(
            color = primaryColor.copy(alpha = alpha),
            radius = radius,
            center = rippleOrigin,
          )
        }
      }
    }
  }
}
