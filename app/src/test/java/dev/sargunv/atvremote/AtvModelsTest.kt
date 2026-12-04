package dev.sargunv.atvremote

import dev.sargunv.atvremote.data.NowPlayingState
import dev.sargunv.atvremote.data.PlaybackState
import dev.sargunv.atvremote.data.TextInputSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtvModelsTest {
  @Test
  fun interpolatedElapsedAdvancesWhenPlayingAndClampsAtDuration() {
    val np =
      NowPlayingState(
        state = PlaybackState.Playing,
        durationSecs = 100.0,
        elapsedSecs = 40.0,
        elapsedTimestampMs = 1_000_000L,
        playbackRate = 1.0f,
      )
    assertEquals(55.0, np.interpolatedElapsedSecs(1_015_000L)!!, 0.001)
    assertEquals(100.0, np.interpolatedElapsedSecs(1_200_000L)!!, 0.001)
  }

  @Test
  fun interpolatedElapsedHoldsSteadyWhenPaused() {
    val np =
      NowPlayingState(
        state = PlaybackState.Paused,
        durationSecs = 100.0,
        elapsedSecs = 42.5,
        elapsedTimestampMs = 1_000_000L,
        playbackRate = 0.0f,
      )
    assertEquals(42.5, np.interpolatedElapsedSecs(1_050_000L)!!, 0.001)
  }

  @Test
  fun primaryDomainStripsAppleAssociatedDomainPrefixes() {
    val session =
      TextInputSession(
        sessionUuidHex = "deadbeef",
        text = "",
        isSecure = true,
        textContentType = "password",
        associatedDomains = listOf("webcredentials:netflix.com", "applinks:www.netflix.com"),
      )
    assertEquals("netflix.com", session.primaryDomain)
    assertTrue(session.isCredentialField)
  }

  @Test
  fun nonSecureSearchFieldIsNotCredentialField() {
    val session =
      TextInputSession(
        sessionUuidHex = "00112233",
        text = "severance",
        isSecure = false,
        textContentType = null,
      )
    assertFalse(session.isCredentialField)
  }

  @Test
  fun nowPlayingHasContentOnlyWhenActive() {
    assertFalse(NowPlayingState(state = PlaybackState.Stopped, title = "Old Video").hasContent)
    assertFalse(NowPlayingState(state = PlaybackState.Idle, title = "Old Video").hasContent)
    assertTrue(NowPlayingState(state = PlaybackState.Playing, title = "Show").hasContent)
    assertTrue(NowPlayingState(state = PlaybackState.Paused, title = "Show").hasContent)
  }
}
