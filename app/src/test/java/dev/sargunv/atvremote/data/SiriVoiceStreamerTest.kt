package dev.sargunv.atvremote.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiriVoiceStreamerTest {
  @Test
  fun linearRmsHandlesSilenceAndFullScale() {
    assertEquals(0f, SiriVoiceStreamer.computeLinearRms(ShortArray(320)), 1e-6f)
    assertEquals(0f, SiriVoiceStreamer.computeLinearRms(ShortArray(0)), 1e-6f)

    val halfScale = ShortArray(320) { 16384 }
    assertEquals(0.5f, SiriVoiceStreamer.computeLinearRms(halfScale), 1e-3f)

    val fullScale = ShortArray(320) { Short.MAX_VALUE }
    assertTrue(SiriVoiceStreamer.computeLinearRms(fullScale) in 0.99f..1.0f)
  }
}
