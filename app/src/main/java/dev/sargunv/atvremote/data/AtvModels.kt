package dev.sargunv.atvremote.data

import kotlinx.serialization.Serializable

@Serializable
data class SavedAppleTv(
  val id: String,
  val name: String,
  val host: String,
  val model: String? = null,
  val companionPort: Int? = null,
  val airplayPort: Int = 7000,
  val companionCredentials: String,
  val airplayCredentials: String? = null,
)

data class DiscoveredAppleTv(
  val id: String,
  val name: String,
  val host: String,
  val model: String? = null,
  val companionPort: Int? = null,
  val airplayPort: Int? = null,
  val isPairable: Boolean = true,
)

enum class ConnectionState {
  Disconnected,
  Connecting,
  Connected,
  Error,
}

enum class PowerState {
  Unknown,
  Asleep,
  Screensaver,
  Awake,
  Idle;

  val isAwake: Boolean
    get() = this == Awake || this == Screensaver || this == Idle
}

enum class PlaybackState {
  Idle,
  Playing,
  Paused,
  Stopped,
  Seeking,
}

data class NowPlayingState(
  val state: PlaybackState = PlaybackState.Idle,
  val title: String? = null,
  val artist: String? = null,
  val album: String? = null,
  val appId: String? = null,
  val appName: String? = null,
  val durationSecs: Double? = null,
  val elapsedSecs: Double? = null,
  val elapsedTimestampMs: Long? = null,
  val playbackRate: Float? = null,
  val artworkBytes: ByteArray? = null,
  val artworkMimeType: String? = null,
  val supportsAbsoluteVolume: Boolean = false,
  val volumeLevel: Float? = null,
) {
  val hasContent: Boolean
    get() =
      state == PlaybackState.Playing ||
        state == PlaybackState.Paused ||
        state == PlaybackState.Seeking

  fun interpolatedElapsedSecs(nowMs: Long = System.currentTimeMillis()): Double? {
    val base = elapsedSecs ?: return null
    val rate = playbackRate ?: if (state == PlaybackState.Playing) 1f else 0f
    val ts = elapsedTimestampMs ?: return base
    if (rate == 0f || state != PlaybackState.Playing) return base
    val deltaSecs = (nowMs - ts).coerceAtLeast(0L) / 1000.0
    val raw = base + deltaSecs * rate
    return durationSecs?.let { raw.coerceIn(0.0, it) } ?: raw.coerceAtLeast(0.0)
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is NowPlayingState) return false
    return state == other.state &&
      title == other.title &&
      artist == other.artist &&
      album == other.album &&
      appId == other.appId &&
      appName == other.appName &&
      durationSecs == other.durationSecs &&
      elapsedSecs == other.elapsedSecs &&
      elapsedTimestampMs == other.elapsedTimestampMs &&
      playbackRate == other.playbackRate &&
      artworkMimeType == other.artworkMimeType &&
      supportsAbsoluteVolume == other.supportsAbsoluteVolume &&
      volumeLevel == other.volumeLevel &&
      artworkBytes.contentEquals(other.artworkBytes)
  }

  override fun hashCode(): Int {
    var result = state.hashCode()
    result = 31 * result + (title?.hashCode() ?: 0)
    result = 31 * result + (artist?.hashCode() ?: 0)
    result = 31 * result + (album?.hashCode() ?: 0)
    result = 31 * result + (appId?.hashCode() ?: 0)
    result = 31 * result + (appName?.hashCode() ?: 0)
    result = 31 * result + (durationSecs?.hashCode() ?: 0)
    result = 31 * result + (elapsedSecs?.hashCode() ?: 0)
    result = 31 * result + (elapsedTimestampMs?.hashCode() ?: 0)
    result = 31 * result + (playbackRate?.hashCode() ?: 0)
    result = 31 * result + (artworkMimeType?.hashCode() ?: 0)
    result = 31 * result + supportsAbsoluteVolume.hashCode()
    result = 31 * result + (volumeLevel?.hashCode() ?: 0)
    result = 31 * result + (artworkBytes?.contentHashCode() ?: 0)
    return result
  }
}

enum class TvKeyboardType {
  Default,
  AsciiCapable,
  NumbersAndPunctuation,
  Url,
  NumberPad,
  PhonePad,
  NamePhonePad,
  EmailAddress,
  DecimalPad,
  Twitter,
  WebSearch,
  AsciiCapableNumberPad,
}

enum class TvReturnKeyType {
  Default,
  Go,
  Google,
  Join,
  Next,
  Route,
  Search,
  Send,
  Yahoo,
  Done,
  EmergencyCall,
  Continue,
}

data class TextInputSession(
  val sessionUuidHex: String,
  val text: String,
  val isSecure: Boolean,
  val keyboardType: TvKeyboardType = TvKeyboardType.Default,
  val returnKeyType: TvReturnKeyType = TvReturnKeyType.Default,
  val textContentType: String? = null,
  val title: String? = null,
  val prompt: String? = null,
  val bundleId: String? = null,
  val appName: String? = null,
  val associatedDomains: List<String> = emptyList(),
) {
  /** Best domain hint for password managers (Proton Pass, etc.) and user display. */
  val primaryDomain: String?
    get() =
      associatedDomains
        .firstOrNull()
        ?.let { raw ->
          raw.removePrefix("webcredentials:").removePrefix("applinks:").trim()
        }
        ?.takeIf { it.isNotBlank() }

  val isCredentialField: Boolean
    get() =
      isSecure ||
        textContentType in
          setOf(
            "username",
            "password",
            "new-password",
            "one-time-code",
            "email-address",
          )
}

data class AppEntry(
  val bundleId: String,
  val name: String,
)

data class UserAccountEntry(
  val accountId: String,
  val name: String,
)

enum class RemoteButton {
  Up,
  Down,
  Left,
  Right,
  Menu,
  Select,
  Home,
  VolumeUp,
  VolumeDown,
  Siri,
  Screensaver,
  Sleep,
  Wake,
  PlayPause,
  ChannelIncrement,
  ChannelDecrement,
  Guide,
  PageUp,
  PageDown,
}

enum class TouchPhase {
  Press,
  Hold,
  Release,
  Click,
}

enum class NavigationMode {
  /** Unified Clickpad: tap ring/OK + T9-style directional flick swipes. */
  FlickPad,
  /** Unified Clickpad: tap ring/OK + continuous tvOS `_hidT` glide swipes. */
  GlidePad,
}
