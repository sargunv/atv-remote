package dev.sargunv.atvremote.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import uniffi.atv_ffi.AtvException

class AtvErrorsTest {
  @Test
  fun connectionMessagesHideRawDetail() {
    val detail = "Companion operation timed out: connecting to Companion at 10.0.0.1:49155"
    val message = AtvException.Timeout(detail).connectionErrorMessage()
    assertFalse(message.contains("10.0.0.1"))
    assertFalse(message.contains("detail="))
    assertEquals(
      "Couldn't connect to Apple TV.",
      AtvException.Protocol("Companion protocol error: bad frame").connectionErrorMessage(),
    )
    assertEquals("Couldn't connect to Apple TV.", RuntimeException("x").connectionErrorMessage())
  }

  @Test
  fun authFailureDependsOnContext() {
    val ex = AtvException.AuthenticationFailed("HAP error 0x02: Authentication")
    assertEquals(
      "Incorrect PIN. Check the code on your TV and try again.",
      ex.pairingErrorMessage("fallback"),
    )
    assertEquals(
      "Apple TV no longer recognizes this phone. Pair it again from the device menu.",
      ex.connectionErrorMessage(),
    )
    assertEquals("fallback", AtvException.Protocol("x").pairingErrorMessage("fallback"))
  }
}
