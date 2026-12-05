package dev.sargunv.atvremote.ui.components

import dev.sargunv.atvremote.data.TouchPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleVirtualTouchpadTest {
  // 400 DPI display: boxWidth = 1.4723 * 1.2 * 400 = 706.704 px,
  // boxHeight = 1.6 * 1.2 * 400 = 768.0 px.
  private fun newPad() = AppleVirtualTouchpad(xdpi = 400f, ydpi = 400f, fallbackDensityDpi = 400f)

  @Test
  fun rightSwipeBiasesStartTo20PercentAndTracksMonotonically() {
    val pad = newPad()
    val events = mutableListOf<AppleVirtualTouchpad.VirtualTouchEvent>()

    pad.begin(x = 500f, y = 500f, timeMs = 1000L)
    assertFalse(pad.isActive)

    // Move right by 100 px (~0.25 in -> ~142 units right of 200 = ~342)
    pad.move(x = 600f, y = 500f, timeMs = 1012L) { events += it }
    assertTrue(pad.isActive)
    assertEquals(2, events.size)
    assertEquals(TouchPhase.Press, events[0].phase)
    assertEquals(200, events[0].x)
    assertEquals(500, events[0].y)
    assertEquals(1000L * 1_000_000L, events[0].timestampNs)

    assertEquals(TouchPhase.Hold, events[1].phase)
    assertTrue("expected x ~342, got ${events[1].x}", events[1].x in 335..348)
    assertEquals(500, events[1].y)
    assertEquals(1012L * 1_000_000L, events[1].timestampNs)

    // Lift after another 150 px right
    pad.end(x = 750f, y = 500f, timeMs = 1024L) { events += it }
    assertFalse(pad.isActive)
    assertEquals(3, events.size)
    assertEquals(TouchPhase.Release, events[2].phase)
    assertTrue("release should include final lift displacement", events[2].x > events[1].x)
    assertTrue(events[2].timestampNs > events[1].timestampNs)
  }

  @Test
  fun upAndLeftSwipesBiasStartTo80PercentAndMoveTowardZero() {
    val pad = newPad()
    val upEvents = mutableListOf<AppleVirtualTouchpad.VirtualTouchEvent>()
    pad.begin(x = 500f, y = 500f, timeMs = 2000L)
    pad.move(x = 500f, y = 350f, timeMs = 2016L) { upEvents += it }
    assertEquals(500, upEvents[0].x)
    assertEquals(800, upEvents[0].y)
    assertTrue("up swipe must decrease y toward 0", upEvents[1].y < 800)

    val leftEvents = mutableListOf<AppleVirtualTouchpad.VirtualTouchEvent>()
    pad.begin(x = 500f, y = 500f, timeMs = 3000L)
    pad.move(x = 350f, y = 500f, timeMs = 3016L) { leftEvents += it }
    assertEquals(800, leftEvents[0].x)
    assertEquals(500, leftEvents[0].y)
    assertTrue("left swipe must decrease x toward 0", leftEvents[1].x < 800)
  }

  @Test
  fun exitingVirtualBoxCleanlyEndsAtEdgeAndRestartsDirectionBiasedBox() {
    val pad = newPad()
    val events = mutableListOf<AppleVirtualTouchpad.VirtualTouchEvent>()

    pad.begin(x = 200f, y = 500f, timeMs = 5000L)
    pad.move(x = 250f, y = 500f, timeMs = 5016L) { events += it }
    // Box right edge is 200 + 0.8 * 706.704 = 765.36 px. Cross it!
    pad.move(x = 800f, y = 500f, timeMs = 5040L) { events += it }

    // Should have: Press(200), Hold(~271), Release(1000), Press(200)
    assertEquals(4, events.size)
    assertEquals(TouchPhase.Release, events[2].phase)
    assertEquals(1000, events[2].x)
    assertEquals(TouchPhase.Press, events[3].phase)
    assertEquals(200, events[3].x)
    assertTrue(events[3].timestampNs > events[2].timestampNs)

    // Subsequent move continues cleanly forward from 200
    pad.move(x = 900f, y = 500f, timeMs = 5056L) { events += it }
    assertEquals(5, events.size)
    assertEquals(TouchPhase.Hold, events[4].phase)
    assertTrue(events[4].x in 335..348)
  }

  @Test
  fun effectiveDpiFallsBackWhenDeviceReportsBogusValue() {
    assertEquals(
      420f,
      AppleVirtualTouchpad.effectiveDpi(reportedDpi = 0f, fallbackDensityDpi = 420f),
      0.01f,
    )
    assertEquals(
      373f,
      AppleVirtualTouchpad.effectiveDpi(reportedDpi = 373f, fallbackDensityDpi = 420f),
      0.01f,
    )
  }
}
