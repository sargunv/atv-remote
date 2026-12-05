package dev.sargunv.atvremote.ui.components

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-Kotlin port of Apple's `TVRUIStandardTouchProcessor` (from iOS `TVRemoteUI.framework`)
 * paired with `RPHIDTouchSession` (`Rapport.framework`, `0..1000` digitizer space).
 *
 * Key properties matching iPhone's built-in Apple TV Remote:
 * - Virtual bounding box matches the physical Siri Remote touchpad scaled by `1.2x`: `1.4723 in *
 *   1.2 = 1.7668 in` wide by `1.6000 in * 1.2 = 1.9200 in` tall, converted to pixels via real
 *   display DPI so sensitivity feels identical on phones and unfolded foldables.
 * - Initial `Press` (`_tPh = 1`) is deferred until movement begins so the dominant swipe axis is
 *   known, biasing the starting point to `20%` (Right/Down) or `80%` (Left/Up) for `800` units
 *   (~1.4–1.5 in) of continuous uninterrupted travel.
 * - Preserves hardware touch timestamps (`_ns`) so tvOS `rapportd` computes accurate gesture
 *   velocity regardless of coroutine/network jitter.
 * - When the finger exits the virtual bounding box during a long continuous scroll, cleanly ends
 *   the virtual touch at the edge and restarts a new direction-biased box at the finger's current
 *   position (Apple's `_endAndRestartTouchesManually:`).
 */
internal class AppleVirtualTouchpad(
  xdpi: Float,
  ydpi: Float,
  fallbackDensityDpi: Float,
) {
  data class VirtualTouchEvent(
    val x: Int,
    val y: Int,
    val phase: dev.sargunv.atvremote.data.TouchPhase,
    val timestampNs: Long,
  )

  private enum class SwipeAxis {
    Up,
    Right,
    Down,
    Left,
  }

  private data class RectF(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
  ) {
    val right: Float
      get() = left + width

    val bottom: Float
      get() = top + height

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
  }

  private val boxWidthPx: Float
  private val boxHeightPx: Float

  private var startX = 0f
  private var startY = 0f
  private var downTimeMs = 0L

  private var prevX = 0f
  private var prevY = 0f
  private var lastSentTimeMs = 0L

  private var active = false
  private var box: RectF? = null

  init {
    val effXdpi = effectiveDpi(xdpi, fallbackDensityDpi)
    val effYdpi = effectiveDpi(ydpi, fallbackDensityDpi)
    boxWidthPx = (SIRI_REMOTE_WIDTH_INCHES * VIRTUAL_BOX_SIZING_RATIO * effXdpi).coerceAtLeast(1f)
    boxHeightPx = (SIRI_REMOTE_HEIGHT_INCHES * VIRTUAL_BOX_SIZING_RATIO * effYdpi).coerceAtLeast(1f)
  }

  val isActive: Boolean
    get() = active

  /** Record initial touch down without emitting yet (preserves tap/hold behavior). */
  fun begin(x: Float, y: Float, timeMs: Long) {
    startX = x
    startY = y
    prevX = x
    prevY = y
    downTimeMs = timeMs
    lastSentTimeMs = timeMs
    active = false
    box = null
  }

  /**
   * Process a drag sample. Emits 0, 1, or 2 events:
   * - First move: `Press` at `start` + `Hold` at `(x, y)`.
   * - Inside virtual box: `Hold` at `(x, y)` (coalesced to >= 8 ms / 120 Hz).
   * - Exiting virtual box: `Release` at edge + `Press` at re-anchored direction-biased box.
   */
  fun move(x: Float, y: Float, timeMs: Long, emit: (VirtualTouchEvent) -> Unit) {
    if (!active) {
      val dir = dominantDirection(startX, startY, x, y)
      val newBox = calculateBox(startX, startY, dir)
      box = newBox
      active = true

      // Preserve exact timing for fast flicks; cap long pre-drag pause to 16 ms so tvOS
      // rapportd's local-time clamp doesn't compress the initial move delta.
      val beganMs = max(downTimeMs, timeMs - 16L)
      val moveMs = max(timeMs, beganMs + 1L)

      val (sx, sy) = mapToDigitizer(startX, startY, newBox)
      emit(
        VirtualTouchEvent(
          x = sx,
          y = sy,
          phase = dev.sargunv.atvremote.data.TouchPhase.Press,
          timestampNs = beganMs * NANOS_PER_MILLI,
        ),
      )

      val (mx, my) = mapToDigitizer(x, y, newBox)
      emit(
        VirtualTouchEvent(
          x = mx,
          y = my,
          phase = dev.sargunv.atvremote.data.TouchPhase.Hold,
          timestampNs = moveMs * NANOS_PER_MILLI,
        ),
      )

      prevX = x
      prevY = y
      lastSentTimeMs = moveMs
      return
    }

    val currentBox = box ?: return
    val inside = currentBox.contains(x, y)

    if (inside && timeMs - lastSentTimeMs < MIN_EVENT_INTERVAL_MS) {
      prevX = x
      prevY = y
      return
    }

    val eventMs = max(timeMs, lastSentTimeMs + 1L)

    if (inside) {
      val (mx, my) = mapToDigitizer(x, y, currentBox)
      emit(
        VirtualTouchEvent(
          x = mx,
          y = my,
          phase = dev.sargunv.atvremote.data.TouchPhase.Hold,
          timestampNs = eventMs * NANOS_PER_MILLI,
        ),
      )
      prevX = x
      prevY = y
      lastSentTimeMs = eventMs
    } else {
      // Finger exited the virtual Siri Remote bounding box: end cleanly at the edge and
      // restart a fresh direction-biased box at the finger's current position.
      val (ex, ey) = mapToDigitizer(x, y, currentBox)
      emit(
        VirtualTouchEvent(
          x = ex,
          y = ey,
          phase = dev.sargunv.atvremote.data.TouchPhase.Release,
          timestampNs = eventMs * NANOS_PER_MILLI,
        ),
      )

      val dir = dominantDirection(prevX, prevY, x, y)
      val nextBox = calculateBox(x, y, dir)
      box = nextBox

      val restartMs = eventMs + 1L
      val (rx, ry) = mapToDigitizer(x, y, nextBox)
      emit(
        VirtualTouchEvent(
          x = rx,
          y = ry,
          phase = dev.sargunv.atvremote.data.TouchPhase.Press,
          timestampNs = restartMs * NANOS_PER_MILLI,
        ),
      )

      prevX = x
      prevY = y
      lastSentTimeMs = restartMs
    }
  }

  /**
   * Finish an active touch at the exact lift position `(x, y)` so fast flicks never lose velocity.
   */
  fun end(x: Float, y: Float, timeMs: Long, emit: (VirtualTouchEvent) -> Unit) {
    if (!active) return
    val currentBox = box
    active = false
    box = null
    if (currentBox == null) return

    val endMs = max(timeMs, lastSentTimeMs + 1L)
    val (ex, ey) = mapToDigitizer(x, y, currentBox)
    emit(
      VirtualTouchEvent(
        x = ex,
        y = ey,
        phase = dev.sargunv.atvremote.data.TouchPhase.Release,
        timestampNs = endMs * NANOS_PER_MILLI,
      ),
    )
    lastSentTimeMs = endMs
  }

  private fun dominantDirection(fromX: Float, fromY: Float, toX: Float, toY: Float): SwipeAxis {
    val dx = toX - fromX
    val dy = toY - fromY
    return if (abs(dx) >= abs(dy)) {
      if (dx >= 0f) SwipeAxis.Right else SwipeAxis.Left
    } else {
      if (dy >= 0f) SwipeAxis.Down else SwipeAxis.Up
    }
  }

  private fun calculateBox(anchorX: Float, anchorY: Float, direction: SwipeAxis): RectF {
    val left =
      when (direction) {
        SwipeAxis.Right -> anchorX - 0.2f * boxWidthPx
        SwipeAxis.Left -> anchorX - 0.8f * boxWidthPx
        SwipeAxis.Up,
        SwipeAxis.Down -> anchorX - 0.5f * boxWidthPx
      }
    val top =
      when (direction) {
        SwipeAxis.Down -> anchorY - 0.2f * boxHeightPx
        SwipeAxis.Up -> anchorY - 0.8f * boxHeightPx
        SwipeAxis.Left,
        SwipeAxis.Right -> anchorY - 0.5f * boxHeightPx
      }
    return RectF(left = left, top = top, width = boxWidthPx, height = boxHeightPx)
  }

  private fun mapToDigitizer(x: Float, y: Float, rect: RectF): Pair<Int, Int> {
    val vx = ((x - rect.left) / rect.width).coerceIn(0f, 1f)
    val vy = ((y - rect.top) / rect.height).coerceIn(0f, 1f)
    val cx = (vx * DIGITIZER_MAX).roundToInt().coerceIn(0, DIGITIZER_MAX)
    val cy = (vy * DIGITIZER_MAX).roundToInt().coerceIn(0, DIGITIZER_MAX)
    return cx to cy
  }

  companion object {
    // Exact physical Siri Remote touchpad dimensions from Apple TVRemoteUI.framework
    // (`___TVRPointSizeOfSiriRemoteOnMainScreen_block_invoke` + `sizingRatio = 1.2`).
    const val SIRI_REMOTE_WIDTH_INCHES = 1.4723f
    const val SIRI_REMOTE_HEIGHT_INCHES = 1.6000f
    const val VIRTUAL_BOX_SIZING_RATIO = 1.2f
    const val DIGITIZER_MAX = 1000
    private const val MIN_EVENT_INTERVAL_MS = 8L
    private const val NANOS_PER_MILLI = 1_000_000L

    fun effectiveDpi(reportedDpi: Float, fallbackDensityDpi: Float): Float =
      if (reportedDpi in 96f..900f) reportedDpi else fallbackDensityDpi.coerceAtLeast(160f)
  }
}
