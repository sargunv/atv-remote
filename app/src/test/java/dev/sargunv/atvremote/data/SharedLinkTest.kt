package dev.sargunv.atvremote.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedLinkTest {
  @Test
  fun returnsBareUrl() {
    assertEquals(
      "https://www.youtube.com/watch?v=abc123",
      extractSharedUrl("https://www.youtube.com/watch?v=abc123"),
    )
  }

  @Test
  fun extractsUrlFromSurroundingProse() {
    assertEquals(
      "https://youtu.be/abc123?si=xyz",
      extractSharedUrl("Check this out! https://youtu.be/abc123?si=xyz via the app"),
    )
  }

  @Test
  fun stripsTrailingPunctuation() {
    assertEquals("https://tv.apple.com/show/x", extractSharedUrl("(https://tv.apple.com/show/x)."))
  }

  @Test
  fun keepsBalancedParentheses() {
    assertEquals(
      "https://en.wikipedia.org/wiki/Alien_(film)",
      extractSharedUrl("https://en.wikipedia.org/wiki/Alien_(film)"),
    )
  }

  @Test
  fun rejectsUrlWithoutHost() {
    assertNull(extractSharedUrl("https://."))
  }

  @Test
  fun returnsFirstOfMultipleUrls() {
    assertEquals("http://a.example/1", extractSharedUrl("http://a.example/1 https://b.example/2"))
  }

  @Test
  fun returnsNullWithoutUrl() {
    assertNull(extractSharedUrl("just some text"))
    assertNull(extractSharedUrl(""))
    assertNull(extractSharedUrl(null))
  }
}
