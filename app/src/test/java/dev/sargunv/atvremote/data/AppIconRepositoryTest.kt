package dev.sargunv.atvremote.data

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconRepositoryTest {
  @Test
  fun parsesItunesLookupAndUpscalesSmallIcons() {
    val tmpDir = Files.createTempDirectory("atv-icons-test").toFile()
    try {
      val repo = AppIconRepository(tmpDir)
      val sample =
        """
        {
          "resultCount": 2,
          "results": [
            {
              "bundleId": "com.netflix.Netflix",
              "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/Purple/100x100bb.png"
            },
            {
              "bundleId": "com.google.ios.youtube",
              "artworkUrl512": "https://is1-ssl.mzstatic.com/image/thumb/Purple/512x512bb.png"
            }
          ]
        }
        """
          .trimIndent()

      val map = repo.parseItunesLookupResponse(sample)
      assertEquals(
        "https://is1-ssl.mzstatic.com/image/thumb/Purple/256x256bb.png",
        map["com.netflix.Netflix"],
      )
      assertEquals(
        "https://is1-ssl.mzstatic.com/image/thumb/Purple/512x512bb.png",
        map["com.google.ios.youtube"],
      )
    } finally {
      tmpDir.deleteRecursively()
    }
  }

  @Test
  fun handlesMalformedItunesPayloadGracefully() {
    val tmpDir = Files.createTempDirectory("atv-icons-bad").toFile()
    try {
      val repo = AppIconRepository(tmpDir)
      assertTrue(repo.parseItunesLookupResponse("not json").isEmpty())
      assertTrue(repo.parseItunesLookupResponse("{}").isEmpty())
    } finally {
      tmpDir.deleteRecursively()
    }
  }

  @Test
  fun skipsItunesLookupForAppleSystemApps() {
    assertFalse(AppIconRepository.shouldLookupOnItunes("com.apple.TVWatchList"))
    assertFalse(AppIconRepository.shouldLookupOnItunes("com.apple.TVSettings"))
    assertTrue(AppIconRepository.shouldLookupOnItunes("com.netflix.Netflix"))
    assertTrue(AppIconRepository.shouldLookupOnItunes("tv.twitch"))
  }

  @Test
  fun expandsArtworkUrlTemplatesSafely() {
    assertEquals(
      "https://is1-ssl.mzstatic.com/image/480x270bb.jpg",
      AppIconRepository.expandArtworkTemplate(
        "https://is1-ssl.mzstatic.com/image/{w}x{h}{c}.{f}",
        480,
        270,
      ),
    )
    assertNull(AppIconRepository.expandArtworkTemplate("file:///etc/passwd", 480, 270))
  }
}
